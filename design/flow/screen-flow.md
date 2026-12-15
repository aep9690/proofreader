# Proofreader screen flow

Exported from the "Proof tracker screen flow" whiteboard. Every arrow is one-way and labelled with the action that triggers it.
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
  ingType -->|flour, water, salt| enterWeight[Enter the weight]
  leavenType -->|pick one| enterWeight
  enterWeight -->|confirm| goNew2([go: New Recipe])

  %% Container
  plus1 -->|Container| pickContainer[Pick a container]
  pickContainer -->|saved or free-form| goNew3([go: New Recipe])
  pickContainer -->|tap +| scanContainer[Scan empty container]
  scanContainer -->|enough data| nameIt[Name it]
  nameIt -->|Save| goNew3

  %% First measurement
  plus1 -->|Dough| scanDough[Scan dough]
  scanDough -->|keeps failing| fix[Shows what to fix]
  fix -->|fixed| scanDough
  scanDough -->|enough data| done[Done]
  done -->|after a moment| doughTemp[Dough temperature]
  doughTemp -->|Next| mixing[Mixing time]
  mixing -->|Next| graph[Estimate and graph]

  %% Graph
  graph -->|tap home icon| goRecipes4([go: Recipes])
  graph -->|tap settings icon| goSettings([go: Settings])
  graph -->|tap +| plus2([+ menu])
  plus2 -->|Timer| timer[Check timer]
  timer -->|Start or Off| goGraph2([go: graph])
  plus2 -->|Measure| scanAgain[Scan again]
  scanAgain -->|enough data| tempAgain[Temperature again]
  tempAgain -->|Next| goGraph3([go: graph])
  plus2 -->|Finish| goRecipes5([go: Recipes])

  %% Deleting
  recipesD[Recipes - home] -->|swipe, tap trash| deleted1[Deleted, with Undo]
  savedRecipe[Saved recipe] -->|tap history icon| pastBakes[Past bakes]
  pastBakes -->|swipe, tap trash| deleted2[Deleted, with Undo]
```

## Notes from the board

- Android back returns one screen from anywhere.
- Swiping an ingredient removes it.
- Containers are scanned once and saved. Free-form needs no scan.
- Dough with no container chosen opens the picker first.
- A repeat scan can fail the same way the first one does.
- A bake in progress is pinned at the top of Recipes.
- Finishing or deleting can be undone for a few seconds.
