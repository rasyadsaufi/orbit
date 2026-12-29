package com.squid.orbit.feature.gym.ui.nutrition

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.squid.orbit.feature.gym.data.Food
import com.squid.orbit.feature.gym.data.FoodLog
import com.squid.orbit.feature.gym.data.MealType
import com.squid.orbit.feature.gym.data.MealTemplate
import com.squid.orbit.feature.gym.data.MealTemplateItem
import com.squid.orbit.feature.gym.domain.nutrientsFor
import com.squid.orbit.feature.gym.data.NutritionGoal
import com.squid.orbit.feature.gym.data.NutritionRepository
import com.squid.orbit.feature.gym.data.PortionUnit
import com.squid.orbit.feature.gym.domain.NutritionDay
import com.squid.orbit.feature.gym.domain.commonFoods
import com.squid.orbit.feature.gym.domain.isFoodSearchable
import com.squid.orbit.feature.gym.domain.nutritionDay
import com.squid.orbit.feature.gym.domain.snapshotOf
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * The nutrition state: which day is open, what is in it, and the catalogue.
 *
 * The diary is **scoped to the selected date** — moving to another day swaps one
 * query, and no part of this ever holds a year of meals in memory. The catalogue
 * is observed whole because it is small and every tab of the Add Food screen
 * slices the same list.
 */
@Immutable
data class NutritionState(
    val ready: Boolean = false,
    val date: LocalDate = LocalDate.now(),
    val day: NutritionDay = NutritionDay(LocalDate.now()),
    val goal: NutritionGoal = NutritionGoal(),
    val foods: List<Food> = emptyList(),
    val recent: List<Food> = emptyList(),
    val favourites: List<Food> = emptyList(),
) {
    val custom: List<Food> get() = foods.filter { it.isCustom }
    val common: List<Food> get() = commonFoods(foods)

    fun foodOf(id: Long?): Food? = foods.firstOrNull { it.id == id }

    val isToday: Boolean get() = date == LocalDate.now()

    /** Nothing ahead of today is worth stepping to — there is no food there yet. */
    val canGoForward: Boolean get() = date < LocalDate.now()
}

/** A line of feedback: a save, a refusal, a problem in the catalogue file. */
@Immutable
data class NutritionNotice(val message: String, val isError: Boolean = false)

class NutritionViewModel(private val repo: NutritionRepository) : ViewModel() {

    private val _date = MutableStateFlow(LocalDate.now())
    private val _logs = MutableStateFlow<List<FoodLog>>(emptyList())
    private var logsJob: Job? = null
    private var watchingDay: Long? = null

    val state: StateFlow<NutritionState> = combine(
        _date,
        _logs,
        repo.goal,
        repo.foods,
        combine(repo.recentFoods(30), repo.favouriteFoods) { recent, favourites ->
            recent to favourites
        },
    ) { date, logs, goal, foods, (recent, favourites) ->
        NutritionState(
            ready = true,
            date = date,
            day = nutritionDay(date, logs),
            goal = goal ?: NutritionGoal(),
            foods = foods,
            recent = recent,
            favourites = favourites,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = NutritionState(),
    )

    /** A day-specific dashboard snapshot independent of the diary's navigation. */
    fun dashboardFuel(date: LocalDate) = combine(repo.logsOn(date.toEpochDay()), repo.goal) { logs, goal ->
        nutritionDay(date, logs).totals to (goal ?: NutritionGoal())
    }

    val mealTemplates = repo.templates

    fun saveMealTemplate(name: String, meal: MealType, logs: List<FoodLog>) = viewModelScope.launch {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || logs.isEmpty()) return@launch
        val items = logs.map { log ->
            val food = state.value.foodOf(log.foodId)
            val unit = PortionUnit.find(log.quantityUnit)
            if (food == null || unit == null || food.nutrientsFor(log.quantity, unit) == null) {
                _notice.value = NutritionNotice("A food or serving in this meal is no longer available.", true)
                return@launch
            }
            MealTemplateItem(0, 0, food.id, food.name, log.quantity, unit.name)
        }
        repo.saveTemplate(MealTemplate(name = trimmed, mealType = meal), items)
        _notice.value = NutritionNotice("Meal template saved.")
    }

    fun applyMealTemplate(id: Long, meal: MealType, date: LocalDate) = viewModelScope.launch {
        val count = repo.applyTemplate(id, meal, date.toEpochDay())
        _notice.value = if (count > 0) NutritionNotice("Added " + count + " foods from template.")
        else NutritionNotice("This template contains a food or unit that is no longer available.", true)
    }

    private val _notice = MutableStateFlow<NutritionNotice?>(null)
    val notice: StateFlow<NutritionNotice?> = _notice.asStateFlow()

    private val _searchResults = MutableStateFlow<List<Food>>(emptyList())
    val searchResults: StateFlow<List<Food>> = _searchResults.asStateFlow()

    private val _searching = MutableStateFlow(false)
    val searching: StateFlow<Boolean> = _searching.asStateFlow()

    init {
        watchDay(_date.value)
        viewModelScope.launch {
            // Bringing the bundled catalogue up to date is idempotent and cheap
            // when nothing changed, so it simply runs on every start.
            val sync = repo.syncCatalogue()
            if (sync.problems.isNotEmpty()) {
                _notice.value = NutritionNotice(
                    "Food catalogue: ${sync.problems.size} entries were skipped.",
                    isError = true,
                )
            }
        }
        viewModelScope.launch {
            _date.collect { date -> watchDay(date) }
        }
    }

    private fun watchDay(date: LocalDate) {
        val epochDay = date.toEpochDay()
        if (watchingDay == epochDay && logsJob != null) return
        watchingDay = epochDay
        logsJob?.cancel()
        logsJob = viewModelScope.launch {
            repo.logsOn(epochDay).collect { _logs.value = it }
        }
    }

    // ----------------------------------------------------------------- date

    fun stepDay(delta: Long) {
        val next = _date.value.plusDays(delta)
        // The diary does not run into the future: there is nothing to log there.
        if (delta > 0 && next > LocalDate.now()) return
        _date.value = next
    }

    fun selectDate(date: LocalDate) {
        _date.value = if (date > LocalDate.now()) LocalDate.now() else date
    }

    fun goToToday() {
        _date.value = LocalDate.now()
    }

    fun dismissNotice() {
        _notice.value = null
    }

    // --------------------------------------------------------------- search

    fun search(query: String) = viewModelScope.launch {
        if (!isFoodSearchable(query)) {
            _searchResults.value = emptyList()
            _searching.value = false
            return@launch
        }
        _searching.value = true
        _searchResults.value = repo.searchFoods(query)
        _searching.value = false
    }

    fun clearSearch() {
        _searchResults.value = emptyList()
        _searching.value = false
    }

    // ---------------------------------------------------------------- diary

    /**
     * Logs a food onto the open day.
     *
     * The snapshot is built here, from the food as it is right now, and the
     * entry keeps it forever — see `snapshotOf`.
     */
    fun logFood(
        food: Food,
        quantity: Double,
        unit: PortionUnit,
        meal: MealType,
        onLogged: () -> Unit = {},
    ) = viewModelScope.launch {
        val entry = snapshotOf(
            food = food,
            quantity = quantity,
            unit = unit,
            meal = meal,
            epochDay = _date.value.toEpochDay(),
        )
        repo.addLog(entry)
        onLogged()
    }

    /** Changes an entry's amount. Rescales its own snapshot; never re-reads the food. */
    fun updateLogQuantity(log: FoodLog, quantity: Double, unit: PortionUnit) =
        viewModelScope.launch {
            repo.updateLog(log.copy(quantity = quantity, quantityUnit = unit.name))
        }

    fun moveLog(log: FoodLog, meal: MealType = log.mealType, date: LocalDate? = null) =
        viewModelScope.launch {
            repo.updateLog(
                log.copy(
                    mealType = meal,
                    epochDay = date?.toEpochDay() ?: log.epochDay,
                ),
            )
        }

    fun deleteLog(logId: Long) = viewModelScope.launch { repo.deleteLog(logId) }

    // ------------------------------------------------------------ catalogue

    fun createCustomFood(food: Food, onCreated: (Long) -> Unit = {}) = viewModelScope.launch {
        val id = repo.createCustomFood(food)
        if (id == null) {
            _notice.value = NutritionNotice(
                "That food needs a name and a calorie value, and no negative numbers.",
                isError = true,
            )
            return@launch
        }
        onCreated(id)
    }

    fun updateCustomFood(food: Food, onSaved: () -> Unit = {}) = viewModelScope.launch {
        if (repo.updateCustomFood(food)) {
            onSaved()
        } else {
            _notice.value = NutritionNotice(
                "That food could not be saved. Built-in foods are not editable — " +
                    "duplicate it first.",
                isError = true,
            )
        }
    }

    fun duplicateAsCustom(foodId: Long, onDuplicated: (Long) -> Unit = {}) =
        viewModelScope.launch {
            val id = repo.duplicateAsCustom(foodId)
            if (id == null) {
                _notice.value = NutritionNotice("That food could not be copied.", isError = true)
            } else {
                onDuplicated(id)
            }
        }

    /**
     * Reads how many diary entries a food has produced, so the delete
     * confirmation can say plainly that they will all survive it.
     */
    fun loadLogCount(foodId: Long, onLoaded: (Int) -> Unit) =
        viewModelScope.launch { onLoaded(repo.logCountFor(foodId)) }

    fun deleteCustomFood(foodId: Long, onDeleted: () -> Unit = {}) = viewModelScope.launch {
        if (repo.deleteCustomFood(foodId)) {
            onDeleted()
        } else {
            _notice.value =
                NutritionNotice("Built-in foods cannot be deleted.", isError = true)
        }
    }

    fun toggleFavourite(food: Food) =
        viewModelScope.launch { repo.setFavourite(food.id, !food.favourite) }

    // ---------------------------------------------------------------- goals

    fun updateGoal(goal: NutritionGoal) = viewModelScope.launch { repo.updateGoal(goal) }

    class Factory(private val repo: NutritionRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(NutritionViewModel::class.java)) {
                "Unknown ViewModel: ${modelClass.name}"
            }
            return NutritionViewModel(repo) as T
        }
    }
}
