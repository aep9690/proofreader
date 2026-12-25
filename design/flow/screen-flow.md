# Proofreader screen flow

Exported from the "Proof tracker screen flow" whiteboard, then updated with the decisions in `../DESIGN.md`. Every arrow is one-way and labelled with the action that triggers it.
Stadium shapes are menus behind the + button; `go:` nodes jump to a screen drawn elsewhere.

```mermaid
flowchart TD
  open([App opens]) -->|launch| recipes[Recipes - home]

  %% Settings
  recipes -->|tap settings icon| settings[Settings]
  settings -->|back| goRecipes1([go: Recipes])
  settings -->|set up| haSetup[Home Assistant setup]
  haSetup -->|signed in| haSensor[Pick the sensor]
  haSensor -->|sensor picked| settingsConn[Settings - connected]
  settingsConn -->|back| goRecipes2([go: Recipes])

  %% Tests, only while developing
  settings -->|tap To do| todo[To do - list of tests]
  todo -->|tap a test| test[Test: goal, requirements, instructions]
  test -->|Start or Continue| goScan([go: scan page])
  scanPage[Scan page, while developing] -->|tap settings icon| goSettings2([go: Settings])
  scanPage -->|see steps| goTest([go: Test])

  %% Recipe
  recipes -->|tap + or a recipe| newRecipe[New Recipe]
  recipes -->|tap active bake| goGraph1([go: graph])
  newRecipe -->|tap ingredient| editWeight[Edit the weight]
  editWeight -->|confirm| goNew1([go: New Recipe])
  newRecipe -->|+ then Save| goRecipes3([go: Recipes])
  newRecipe -->|tap +| plus1([+ menu])

  %% Ingredients
  plus1 -->|add ingredient| ingType([Ingredient type])
  ingType -->|Leaven| leavenType([Leaven type])
  ingType -->|flour, water, salt, sugar, fat, milk, eggs| enterWeight[Enter the weight]
  leavenType -->|pick one| enterWeight
  enterWeight -->|confirm| goNew2([go: New Recipe])

  %% Container
  plus1 -->|Container| pickContainer[Pick a container]
  pickContainer -->|saved, free-form or skip| goNew3([go: New Recipe])
  pickContainer -->|tap +| measureHow([How to measure it])
  measureHow -->|weigh water| water[Water weight and depth, step by step]
  measureHow -->|type sizes| sizes[Rim width, depth, base width]
  measureHow -->|scan| scanContainer[Scan empty container]
  water -->|Done| nameIt[Name it]
  sizes -->|Done| nameIt
  scanContainer -->|seen enough of it| nameIt
  scanContainer -->|keeps failing| measureHow
  nameIt -->|Save| goNew3

  %% First measurement
  plus1 -->|Dough| tapDough[Tap the dough]
  tapDough -->|tapped| scanDough[Scan dough]
  scanDough -->|can't reach the back| turn[Paused: turn the bowl]
  turn -->|turned, dough tapped again| scanDough
  scanDough -->|keeps failing| fix[Shows what to fix]
  fix -->|fixed| scanDough
  scanDough -->|seen enough of the way round| done[Done]
  done -->|first of two| tapDough
  done -->|second of two| weight[Dough weight]
  weight -->|Next or Skip| doughTemp[Dough temperature]
  doughTemp -->|Next| mixing[Mixing time]
  mixing -->|Next| estimate[Estimate and graph]

  %% Graph
  estimate -->|tap home icon| goRecipes4([go: Recipes])
  estimate -->|tap settings icon| goSettings([go: Settings])
  estimate -->|tap +| plus2([+ menu])
  plus2 -->|Timer| timer[Check timer]
  timer -->|Start or Off| goGraph2([go: graph])
  plus2 -->|Measure| scanAgain[Scan again]
  scanAgain -->|seen enough of the way round| tempAgain[Temperature again]
  tempAgain -->|Next| goGraph3([go: graph])
  plus2 -->|Dough is ready| goGraph4([go: graph, moment saved])
  plus2 -->|Finish| goRecipes5([go: Recipes])

  %% Rating, once baked
  recipesR[Recipes - home] -->|tap finished bake| rate[Under, right or over?]
  pastBakesR[Past bakes] -->|tap a bake| rate
  rate -->|pick one| goRecipes6([go: Recipes])

  %% Deleting
  recipesD[Recipes - home] -->|swipe, tap trash| deleted1[Deleted, with Undo]
  savedRecipe[Saved recipe] -->|tap history icon| pastBakes[Past bakes]
  pastBakes -->|swipe, tap trash| deleted2[Deleted, with Undo]
```

The To do screens and the scan page are for development. Until Recipes exists, the scan page is the app's main screen, and back from Settings goes there.

## Notes from the board

- Android back returns one screen from anywhere.
- Swiping an ingredient removes it.
- Containers are measured once and saved: with water, sizes or a scan. Free-form needs none.
- Dough with no container chosen opens the picker first, which can be skipped.
- A repeat scan also starts with a tap on the dough. It can pause or fail the same way the first one does.
- The estimate shows a range, or "not sure yet".
- A bake in progress is pinned at the top of Recipes.
- Finishing or deleting can be undone for a few seconds.
