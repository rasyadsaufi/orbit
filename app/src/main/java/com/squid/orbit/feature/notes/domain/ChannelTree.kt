package com.squid.orbit.feature.notes.domain

import androidx.compose.runtime.Immutable
import com.squid.orbit.feature.notes.data.Channel

/**
 * The channel hierarchy, derived from flat rows.
 *
 * Every row carries only `parentChannelId`. Depth, ordering, what is visible with
 * a branch collapsed, and whether a move is legal are all computed here — never
 * stored, never decided in a composable. That is what keeps the tree on screen
 * and the tree in the database from disagreeing after a move.
 *
 * All of it is pure Kotlin over a list, so the rules that matter — cycle
 * prevention above all — are testable without a device.
 */

/** How deep the indentation is allowed to go before it stops growing. */
const val MaxIndentDepth = 4

/** One channel in the tree, with everything under it. */
@Immutable
data class ChannelNode(
    val channel: Channel,
    val depth: Int,
    val children: List<ChannelNode>,
) {
    val id: Long get() = channel.id
    val hasChildren: Boolean get() = children.isNotEmpty()
}

/** One row of the rendered tree, after collapsed branches have been dropped. */
@Immutable
data class VisibleChannel(
    val channel: Channel,
    val depth: Int,
    val hasChildren: Boolean,
    val expanded: Boolean,
) {
    val id: Long get() = channel.id

    /**
     * Indentation steps to draw.
     *
     * Clamped at [MaxIndentDepth]: past that the name would start walking off the
     * right edge of a phone. The *hierarchy* is untouched — only the drawing
     * stops getting wider, so a channel eight levels down is still eight levels
     * down in the data and still moves and deletes as one.
     */
    val indent: Int get() = depth.coerceAtMost(MaxIndentDepth)
}

/**
 * Builds the forest.
 *
 * Two defences against data that should be impossible:
 *
 * - A channel whose parent no longer exists is treated as a **root** rather than
 *   dropped. A row that has quietly lost its parent must still be reachable —
 *   silently hiding somebody's notes is far worse than showing them at the top
 *   level.
 * - Traversal carries a `visited` set, so a cycle that somehow reached the
 *   database produces a finite tree instead of a stack overflow. `canMove` is
 *   what stops one being created; this is the belt to that's braces.
 */
fun channelForest(channels: List<Channel>): List<ChannelNode> {
    if (channels.isEmpty()) return emptyList()

    val byId = channels.associateBy { it.id }
    val childrenOf = HashMap<Long, MutableList<Channel>>()
    val roots = mutableListOf<Channel>()

    for (channel in channels) {
        val parentId = channel.parentChannelId
        if (parentId == null || parentId == channel.id || !byId.containsKey(parentId)) {
            roots += channel
        } else {
            childrenOf.getOrPut(parentId) { mutableListOf() } += channel
        }
    }

    fun build(channel: Channel, depth: Int, visited: Set<Long>): ChannelNode {
        val seen = visited + channel.id
        val kids = childrenOf[channel.id]
            .orEmpty()
            .filter { it.id !in seen }
            .sortedWith(siblingOrder)
            .map { build(it, depth + 1, seen) }
        return ChannelNode(channel, depth, kids)
    }

    return roots.sortedWith(siblingOrder).map { build(it, 0, emptySet()) }
}

/** Manual order first; name is the tiebreak so two new siblings never flicker. */
private val siblingOrder: Comparator<Channel> =
    compareBy<Channel> { it.sortOrder }.thenBy { it.name.lowercase() }.thenBy { it.id }

/**
 * The tree flattened for a list, with collapsed branches folded away.
 *
 * A collapsed channel still appears — it is its *children* that disappear, which
 * is the whole point of the chevron.
 */
fun visibleChannels(channels: List<Channel>): List<VisibleChannel> {
    val out = mutableListOf<VisibleChannel>()

    fun walk(node: ChannelNode) {
        out += VisibleChannel(
            channel = node.channel,
            depth = node.depth,
            hasChildren = node.hasChildren,
            expanded = node.channel.expanded,
        )
        if (node.channel.expanded) node.children.forEach(::walk)
    }

    channelForest(channels).forEach(::walk)
    return out
}

/** Every channel under [rootId], at any depth. Does not include the root. */
fun descendantIdsOf(channels: List<Channel>, rootId: Long): Set<Long> {
    val childrenOf = channels.groupBy { it.parentChannelId }
    val found = LinkedHashSet<Long>()
    val queue = ArrayDeque<Long>()
    queue += rootId
    while (queue.isNotEmpty()) {
        val current = queue.removeFirst()
        for (child in childrenOf[current].orEmpty()) {
            // The guard makes a malformed cycle terminate instead of hanging.
            if (found.add(child.id)) queue += child.id
        }
    }
    return found
}

/**
 * The whole branch — the channel and everything under it — **deepest first**.
 *
 * The order matters for deletion: removing children before their parent means
 * there is never a moment where a surviving row points at a row that is gone.
 */
fun branchIdsDeepestFirst(channels: List<Channel>, rootId: Long): List<Long> {
    val depths = HashMap<Long, Int>()
    val byId = channels.associateBy { it.id }

    fun depthOf(id: Long): Int {
        depths[id]?.let { return it }
        var depth = 0
        var cursor = byId[id]?.parentChannelId
        val seen = hashSetOf(id)
        while (cursor != null && seen.add(cursor)) {
            depth++
            cursor = byId[cursor]?.parentChannelId
        }
        depths[id] = depth
        return depth
    }

    val branch = descendantIdsOf(channels, rootId) + rootId
    return branch.sortedByDescending { depthOf(it) }
}

/** Why a move was refused, so the UI can say something specific. */
sealed interface MoveCheck {
    data object Allowed : MoveCheck

    /** The channel is already there. Harmless, but not worth a write. */
    data object AlreadyThere : MoveCheck

    /** The target is the channel itself. */
    data object IntoItself : MoveCheck

    /** The target is somewhere inside the channel being moved. */
    data object IntoOwnDescendant : MoveCheck

    /** One of the two rows does not exist any more. */
    data object Incompatible : MoveCheck

    data object Missing : MoveCheck

    val isAllowed: Boolean get() = this is Allowed
}

/**
 * Whether [movingId] may be re-parented under [newParentId].
 *
 * ## The cycle rule
 *
 * A tree stops being a tree the moment a channel becomes its own ancestor. Move
 * `A` (which contains `B`) inside `B` and the branch detaches from every root:
 * `A`'s parent is `B`, `B`'s parent is `A`, and neither is reachable from the top
 * level again. Every note under them is still in the database and permanently
 * unreachable in the UI.
 *
 * So the check is not "is the target my child" but "is the target anywhere in my
 * subtree", walked with [descendantIdsOf]. Moving to the root (`newParentId` =
 * null) is always safe — it can only ever shorten a path.
 */
fun canMove(channels: List<Channel>, movingId: Long, newParentId: Long?): MoveCheck {
    val moving = channels.firstOrNull { it.id == movingId } ?: return MoveCheck.Missing
    if (newParentId == null) {
        return if (moving.parentChannelId == null) MoveCheck.AlreadyThere else MoveCheck.Allowed
    }
    if (newParentId == movingId) return MoveCheck.IntoItself
    val target = channels.firstOrNull { it.id == newParentId } ?: return MoveCheck.Missing
    if (moving.parentChannelId == newParentId) return MoveCheck.AlreadyThere
    if (newParentId in descendantIdsOf(channels, movingId)) return MoveCheck.IntoOwnDescendant
    if (!target.canContainChildren) return MoveCheck.Incompatible
    return MoveCheck.Allowed
}

/** Channels a given channel may legally be moved into. Drives the move picker. */
fun validMoveTargets(channels: List<Channel>, movingId: Long): List<Channel> {
    val forbidden = descendantIdsOf(channels, movingId) + movingId
    return channels.filter { it.id !in forbidden && it.canContainChildren }
}

/** Root → … → the channel itself. Empty when the id is unknown. */
fun channelPath(channels: List<Channel>, channelId: Long?): List<Channel> {
    if (channelId == null) return emptyList()
    val byId = channels.associateBy { it.id }
    val path = ArrayDeque<Channel>()
    var cursor = byId[channelId]
    val seen = HashSet<Long>()
    while (cursor != null && seen.add(cursor.id)) {
        path.addFirst(cursor)
        cursor = cursor.parentChannelId?.let { byId[it] }
    }
    return path.toList()
}

/** `Work / Projects / NAS` — a breadcrumb for headers and search results. */
fun channelPathLabel(
    channels: List<Channel>,
    channelId: Long?,
    separator: String = " / ",
): String = channelPath(channels, channelId).joinToString(separator) { it.name }

/** Direct children only, in the order they are drawn. */
fun childrenOf(channels: List<Channel>, parentId: Long?): List<Channel> =
    channels.filter { it.parentChannelId == parentId }.sortedWith(siblingOrder)

/**
 * A channel name, tidied.
 *
 * Trimmed, collapsed whitespace, and spaces turned into hyphens so the `#name`
 * style in the tree reads as one token. Deliberately *not* stripped of accents or
 * forced to ASCII — this is somebody's own filing system, not a URL.
 */
fun normaliseChannelName(raw: String): String =
    raw.trim().replace(Regex("\\s+"), "-")

/** Whether a name is usable at all. Duplicates are allowed; blank is not. */
fun isValidChannelName(raw: String): Boolean = normaliseChannelName(raw).isNotEmpty()
