# The Orbit food catalogue

`foods.json` is the built-in food list. It is a plain file — edit it, rebuild the
app, and the catalogue updates in place without losing a single diary entry.

This exists so that real Malaysian Food Composition Database (MyFCD) figures can
be added by hand, from the source, rather than guessed at by the app.

---

## How the import behaves

On every launch the app reads this file and upserts by `externalId`:

| Situation | What happens |
|---|---|
| `externalId` not in the database | The food is inserted. |
| `externalId` present, `revision` **higher** than stored | The food's figures are updated in place. |
| `externalId` present, `revision` same or lower | Left alone. |
| A food in the database with no matching `externalId` | Left alone — this is how custom foods survive. |

Three things are **never** overwritten by an import:

- **Custom foods.** The importer only ever touches rows that came from this file.
- **Your favourites.** The `favourite` flag is yours; an update keeps it.
- **Diary entries.** Every logged entry carries its own nutrition snapshot, so
  correcting a food here changes what you log *tomorrow* and never what you
  logged last month. That is the whole point of the snapshot.

**To correct a figure, change the value and bump `revision`.** Forgetting to bump
it means the change is ignored.

---

## Field reference

```json
{
  "externalId": "my.rice.white.cooked",
  "revision": 1,
  "name": "White rice, cooked",
  "malayName": "Nasi putih",
  "brand": "",
  "aliases": ["nasi", "rice", "nasi putih"],

  "basis": "PER_100G",
  "basisQuantity": 100,
  "basisUnit": "GRAM",
  "servingLabel": "bowl",
  "servingSize": 180,

  "caloriesKcal": 130,
  "proteinG": 2.7,
  "carbsG": 28.2,
  "fatG": 0.3,
  "fibreG": 0.4,

  "sourceType": "REFERENCE",
  "sourceName": "Generic food composition reference",
  "sourceReference": "Standard value for cooked white rice. Not yet checked against MyFCD.",
  "sourceDate": "",
  "commonRank": 1
}
```

### Identity

- **`externalId`** — required, unique, permanent. Anything stable; the dotted
  style above just keeps the file readable. **Never reuse or renumber these**, or
  an edit will land on the wrong food.
- **`revision`** — integer. Bump it whenever you change a figure.
- **`name`** — what the food is called. Shown first.
- **`malayName`** — optional. Shown as the subtitle and searchable.
- **`aliases`** — optional. Every other word someone might type: `roti prata`
  for roti canai, `fried rice` for nasi goreng. Searching covers name, Malay
  name, brand and all aliases in one pass.

### The nutrition basis — the field to get right

`basis` must be one of:

- **`PER_100G`** — the figures describe 100 g. Solids.
- **`PER_100ML`** — the figures describe 100 ml. Drinks.
- **`PER_SERVING`** — the figures describe one serving, named by `servingLabel`.

`basisQuantity` is `100` for the per-100 bases, and normally `1` for per-serving.

**`servingSize` is expressed in the basis unit, not always grams.** For a
per-100 g rice served in 180 g bowls it is `180`. For a per-100 ml drink served
in 200 ml cups it is `200`. Leave it out when nobody knows how big a serving is —
the app then simply does not offer bowls for that food, which is better than
inventing a weight.

`servingLabel` may be any of: `piece`, `serving`, `bowl`, `plate`, `cup`,
`packet`, `slice`, `tablespoon`, `teaspoon`.

### Nutrition

`caloriesKcal` is required. `proteinG`, `carbsG`, `fatG` and `fibreG` are each
optional.

**Leave a macro out rather than guessing it.** A missing value is stored as
genuinely unknown, and the app counts it as unknown in the daily totals instead
of adding a zero. If MyFCD gives you energy and carbohydrate but no fat, write
those two and omit the rest — that is a more useful entry than a confident wrong
one.

Negative values are rejected on import.

### Provenance

`sourceType` must be one of:

- **`REFERENCE`** — a real composition figure from a named source. Put the source
  in `sourceName` and enough detail in `sourceReference` for it to be checked.
- **`ESTIMATE`** — a typical figure for a prepared dish that varies by recipe,
  vendor and portion. The app labels these **Reference estimate** in the UI and
  suggests duplicating them as a custom food. Use this for anything like nasi
  lemak or char kuey teow, where no single number is true.
- `CUSTOM` is what the app writes for foods you create in the app. Don't use it
  here.

`commonRank` puts a food in the **Common** tab; `0` or omitted keeps it out.
Lower numbers sort first.

---

## Adding MyFCD entries

MyFCD (<https://myfcd.moh.gov.my>) is published by the Nutrition Division of
Malaysia's Ministry of Health and gives energy, protein, fat, carbohydrate and
dietary fibre, normally per 100 g.

Look up the food, copy the figures across, and record where they came from:

```json
"sourceType": "REFERENCE",
"sourceName": "Malaysian Food Composition Database (MyFCD)",
"sourceReference": "MyFCD entry <code or name>, Ministry of Health Malaysia",
"sourceDate": "2015"
```

Two things to keep in mind:

- **Check the basis.** MyFCD is normally per 100 g of the food *as analysed*.
  Raw and cooked differ substantially for rice and meat.
- **Don't bulk-copy the database.** Its redistribution terms are not stated, and
  this file is meant for the foods you actually eat, entered deliberately. A
  curated hundred is worth more than a scraped thousand.

## What is in the file today

Only foods whose composition is stable and well established — plain rice, eggs,
chicken, fish, tofu, tempeh, fruit, vegetables, bread, milk, oil. Their
`sourceName` says *Generic food composition reference*, which is exactly what
they are: standard values, not yet checked against MyFCD.

There are deliberately **no prepared dishes** — no nasi lemak, no roti canai, no
mee goreng. Their macros vary too much to state without a source, and inventing
them would make the app confidently wrong about food you are making decisions
from. Add them here with MyFCD figures, or create them in the app as custom foods
with numbers you trust.
