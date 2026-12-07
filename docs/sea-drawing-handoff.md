# Handoff: drawing sea routes that aren't stored legs

**Update (2026-12-07):** the floods are gone from the plugin. Each ad-hoc trip
is now one `SeaSearch`, a port of master's old sailing search: one state per
tile, free turns, hull checked along each move, aimed by open-water ticks. Its
way is both the price and the drawing. See [sailing.md](sailing.md). Choosing
which moorings to try is still open; the rest of this note describes the
earlier state.

This note describes an open problem in the sailing branch: how to draw, and
plan, the stretches at sea that are worked out for a single route request.
It explains the problem, what has been tried, and the option of moving the
work offline into the tooling repo and storing the result in the collision
map. Read [sailing.md](sailing.md) and [collision-map.md](collision-map.md)
first. This note assumes them.

Branch: `experiment/sailing-lean`, worktree `~/shortest-path-sailing-lean`.
The latest work, from commit 88cb107f onwards, is local only. It is also on
`experiment/sailing-lean-sync` on the `mpickering` fork, which is how cedric
gets it.

## The problem

A route can sail in two ways:

- **Mooring to mooring.** These trips use *stored legs*. The tooling works them
  out offline with a full search over (tile, heading), checking the whole hull.
  They are replayed move by move, so they are always right.
- **Ad hoc.** These are worked out for one route request. One end is somewhere
  that isn't a mooring: a target at sea, or the boat's live position when the
  player is already aboard. There are four of them, all in `SailingQuery`:
  1. A mooring to a target at sea (`Planner.toTargets`).
  2. From the boat at sea to a mooring ("Dock at X", `Planner.fromAboard`).
  3. From the boat at sea to a target at sea (`Planner.fromAboard`).
  4. From a boat still at its berth to a target at sea (`Planner.fromMoored`).

The ad-hoc trips are planned on a cheap flood (`SeaFlood`) that treats the boat
as a point. After the route is found, `SailingQuery.fill` turns each one into
a list of tiles, and the overlay draws straight lines between them. Those
lines have been bad in game. They cut through rocks the boat can't get past,
and they sit a few degrees off any heading the boat can actually hold.

## Hard requirements

These come from the user, word for word: "it does not matter if the line is
exactly the shortest distance. What matters is 1. The route does not go
through obstacles and 2. You can sail directly along the lines. These are HARD
requirements."

In practice:

1. **No obstacles.** Every straight part of a drawn line must be one the
   boat's whole hull (raft, skiff or sloop) can sail along without touching a
   blocked tile. The *planner* must meet this too. A route it picks must be one
   that can be drawn this way, or the route itself is wrong.
2. **Sailable along the lines.** Each straight part must point exactly along
   one of the boat's 16 headings, as the boat moves at its speed. A player who
   points the boat along a line and holds that heading should stay on the line.

These are not required:
- the shortest way;
- smooth or natural-looking turns. The user said sharp corners are not the
  issue; being off-heading is.

An earlier decision by the user still holds: how routes look in game matters
most, and the model doesn't need to be perfect otherwise.

## Why it matters so much in game

The off-route check (`PathScheduler.isNearPath`) measures the player's distance
to each drawn segment. If they are further away than the
`recalculateDistance` setting, the route restarts from where they are. One of
the user's profiles has `recalculateDistance = 2`. So a line that is 1° off a
heading drifts 2 tiles from the boat within about 115 tiles of sailing, and
forces a restart. The client log from two test trips showed 7 off-route
restarts.

## How a boat moves (the facts a solution has to respect)

The code is in `SailingMoves`, `SailingVessel` and `BoatHull`.

- **Headings.** There are 16. They are numbered 0 = south, 4 = west, 8 = north,
  12 = east. The game's orientation has 2048 units per full turn, so 128 per
  heading.
- **Velocity.** Each tick the boat moves its heading's velocity at its speed,
  rounded to quarter tiles. So an in-between heading's real direction depends
  on the speed. At 2 tiles a tick, west-south-west is (−1.75, −0.75) a tick:
  23.2° below west, not 22.5°. A move holds a heading for 1, 2 or 4 ticks, so
  it always ends a whole number of tiles away. For example (−7, −3) over 4
  ticks at that speed.
- **Speed.** Base speeds come from the hull: 1.5 to 3 tiles a tick
  (`BoatSpeed`, 128 units per tile a tick, `FASTEST` = 384). Random speed
  boosts change the in-between headings' directions. In the test trip the boat
  was boosted and moved (−2.25, −1.0) a tick on west-south-west: 24.0°, against
  23.2° at its base speed. A boat can always slow to 1 tile a tick.
- **Turning.** A move of k ticks may turn at most k headings. The turned hull
  must fit where the turn happens.
- **Hulls.** A hull is a rectangle centred on the boat's tile:
  - raft: 1 × 3 tiles;
  - skiff: 2 × 5;
  - sloop: 3 × 10, set 2 tiles towards the bow, so it isn't symmetric
    front to back.

  A tile blocks the hull if it is blocked or has a wall on any side. Touching
  a blocked tile's edge is allowed.
- **Live state.** The client knows the boat's tile, its position within the
  tile (in 128ths), its orientation, its base speed and any boost. The `[sailing-trace]`
  lines in the client log record them every tick.

## The root cause found so far

`SeaFlags` bits 3–5 say a boat kind "can be here" if its hull fits facing
**any** heading. The flood steps between tiles that each pass that test, so
it can string together a path that no single heading can sail.

The case that showed it is west of Remote Island, with a raft. The old drawing
went 2969,2595 → 2960,2591 → 2957,2590 → 2948,2586. On that way:
- tiles 2959,2591 and 2956,2590 fit the raft only facing north or south;
- tiles 2957,2590 and 2958,2590 fit it only facing east or west.

`BoatHull.canMove` says the last two segments can't be sailed at any heading.
The real boat went round to the east. The planner priced the gap as a short
cut, so the problem isn't only in the drawing.

## What has been tried

### 1. Straighten the flood, then snap to headings (the old `SeaLines`)

This is described in sailing.md, "Drawing the route". It followed the flood
back to its source, straightened the result into long lines, and drew each
line as at most two runs on the two headings either side of it.

It failed both requirements:
- **Obstacles.** It only checked that the boat fits on each tile at some
  heading, the same loose test as the flood.
- **Headings.** The corner between the two runs was rounded to a whole tile,
  which tilted both runs. Long runs were cut into 12-tile pieces and rounded
  again, giving (−10, −4) at 21.8° next to (−9, −4) at 24.0°, either side of
  the real 23.2°. A line within a tile of a heading was drawn as itself, not
  on the heading.

### 2. A heading-aware search at runtime (the current state)

Commits 88cb107f, f924271b, 63102af6 and cce725b5. Treat this as a baseline
to beat, or to keep if nothing better turns up.

- **Drawing.** `SteeredSearch` and `BoatHull`, which used to be test-only and
  are what the tooling uses for stored legs, moved to the main sources.
  `SeaLines.sail` runs `SteeredSearch` over the boat's real moves at its base
  speed, with the hull checked on every move. It keeps a point wherever the
  heading changes, and every 12 tiles. A `SeaFlood` guides the search,
  covering 1.1 times the quickest time first, then 2 times if no way is found.
- **Planning.** Each `SeaFlood` step now needs `BoatHull.canMove` to pass,
  facing the step's direction or the opposite one, unless the step stays on
  "wide" tiles.

Results on the cedric benchmark (299 sailing routes, against 63c5dd81):
- every route that was reached is still reached;
- 5 routes got 1–2 ticks longer;
- no drawn stretch went missing;
- route time p95 went from 136 to 223 ms, and the worst from 323 to 489 ms.

The guide flood dominates the drawing time: 60–80 ms, against 2–8 ms for the
search itself.

What this still doesn't solve:
- **Plugin size.** About 650 lines came back into the plugin (`BoatHull`,
  `SteeredSearch`, `SeaGate`). That goes against the point of the lean branch,
  which was to keep the plugin small by doing hard work offline.
- **Planning speed.** The flood is about 1.5 times slower with hull checks.
- **Planner and drawing still differ.** The flood turns for free and accepts
  either facing for the asymmetric sloop. So its cost is only an estimate of
  the drawn way, and in rare cases it could accept a trip the drawing can't
  find. If that happens the stretch is drawn with no tiles.
- **Start of a trip from the boat.** The search starts at any heading. It
  ignores the boat's real heading and its position within the tile.
- **Speed boosts.** Lines are on base-speed headings, so with a boost they
  are about 0.8° off on in-between headings.

## The option to explore: precompute in the tooling, store in the collision map

The plugin already reads offline-built sailing data out of
`collision-map.zip`. More could go there, so the plugin does lookups instead
of searches.

### How the pipeline works

- **Where the code lives.** The tooling repo is shortest-path-tooling. Its
  sailing branch is `experiment/sailing-lean-tooling` on the `mpickering` fork.
  On cedric it is the worktree `~/osrs-pathfinding/worktrees/tooling-sailing-lean`.
  It has the plugin as a submodule pinned to a commit. The sailing builders
  are in its `src/test/java/shortestpath/pathfinder/sailing/`, in the plugin's
  package, so they can use package-private plugin classes:
  - `SailingDataGenerator` is the entry point;
  - `SailingLayerBuilder` finds the sea;
  - `SeaFlagsBuilder` sets the per-tile flags, using an exact distance
    transform for hull clearance;
  - `SailingLegsBuilder` sails the stored legs with `SteeredSearch`.
- **Running it.** `./gradlew sailingData -PshortestPathDir=/path/to/plugin`
  rewrites the `sailing/` entries of the plugin's `collision-map.zip`. Run it
  on cedric.
- **What the plugin loads.** `SplitFlagMap.fromZip` loads only the region
  entries and the `sailing/` folder. `CollisionMap.layers("sailing")` gives
  every `sailing/` entry by name, so a new entry such as `sailing/headings`
  needs no new loading code. `TileLayer` is a ready-made compact per-tile
  format: each region is stored as one value, a small palette or in full.
- **Staying in step.** `sailing/inputs` is a fingerprint of what the layer was
  built from, including a layer version and the leg search's settings.
  `SailingDataTest` fails when it is stale. Changing what the layer holds
  means bumping the version, rerunning `sailingData`, committing the new zip,
  and pinning the tooling's submodule to the matching plugin commit.
- **Current sizes.** `sailing/flags` is 3.1 MB raw and 193 KB compressed.
  `sailing/legs` is 848 KB raw and 269 KB compressed. The whole zip is 2.3 MB.
- **Scale.** There are 2,455,206 sea tiles and 76 moorings. Tiles where a kind
  fits but that aren't "wide" (near rocks or coast, where the hull matters)
  number about 209k for the raft, 218k for the skiff and 496k for the sloop.

### Ideas, roughly from small to large

These are starting points, not decisions.

1. **Fit per heading.** Store a 16-bit mask of the headings the hull fits at,
   for each kind, on each non-wide tile. A wide tile is treated as all
   headings. That is about 2 MB raw, and it should compress well. The
   flood could then step only on tiles that fit facing its direction, without
   `BoatHull` at runtime. Fitting at two tiles doesn't prove the sweep between
   them is clear, though. A stronger version stores, per tile and heading,
   whether the boat can *hold* that heading for one move from there.
2. **Clearance distance.** Store each tile's distance to the nearest obstacle.
   The tooling already computes it. It gives a cheap, cautious hull check at
   runtime, and could keep drawn lines a little off the rocks. The "wide" bit
   is the 1-bit version of this.
3. **A sea road network.** Precompute a sparse graph of open-water points with
   edges that are exact heading runs, already hull-checked, stored like legs.
   Moorings and their legs could be part of it. An ad-hoc trip then becomes a
   short local search from its end onto the network, a graph search, and a
   short local search off it. That makes drawing cheap and exact, and the
   graph's costs could also price the trips for the planner.
4. **Fields towards each mooring.** For each mooring and kind, store the best
   heading at every tile for sailing to it, or the ticks to it. Docking trips
   would then need no search: follow the field from the boat. But the size is
   the catch: 2.3M tiles × 76 moorings × 3 kinds × 4 bits is about 260 MB raw.
   It would only work coarsened or restricted to near the moorings. It also
   doesn't help with targets at sea, which can be anywhere.

Whatever is chosen, the planner and the drawing should come from the same
model. Then a trip the planner accepts can always be drawn, and its cost
matches the line shown.

## Questions to settle with the user

- Should a trip from the boat start on the boat's current heading, and from its
  exact position within the tile?
- Should lines use base speed or live speed? Live speed is exact for the
  moment, but changes as boosts come and go.
- How much plugin code is acceptable, compared with more data in the zip?
- How much route time is acceptable? The current state adds up to about
  170 ms in the worst case.

## How to check a solution

- **A requirement test.** Write a test that fails when either requirement
  breaks. For every drawn ad-hoc stretch in the sailing benchmark scenarios
  (or a sample of sea tiles), check that each segment is a whole number of one
  move vector at the boat's speed, and that `BoatHull.canMove` passes along it.
  There isn't such a test yet.
- **The benchmark, on cedric.**

  ```sh
  export TOOLING=~/osrs-pathfinding/worktrees/tooling-sailing-lean
  ~/osrs-pathfinding/sailing-multimodal/optimise/bench.sh <plugin dir> <tag>
  python3 ~/osrs-pathfinding/sailing-multimodal/optimise/compare.py runs/sailing-lines-base.json runs/sailing-<tag>.json
  ```

  `compare.py` runs from `~/osrs-pathfinding/sailing-multimodal/optimise/`.
  `runs/sailing-lines-base.json` is 63c5dd81, before any of this work.
  `runs/sailing-lines-new4.json` is the current state. Each run's details
  include "Sea" (planning) and "Sailing legs" (drawing) times.
- **Tests.** Run `./gradlew test` on cedric, not locally. One failure is
  known and unrelated: `PluginDependencyRuleTest` flags a scheduler → transport
  dependency added in 63c5dd81.
- **Looking at a place.** A throwaway JUnit test in the plugin's
  `shortestpath.pathfinder.sailing` package can load
  `new CollisionMap(TestWorldData.map())` and `SeaFlags.of(map)`, print a text
  map of an area, and try `BoatHull.canMove` on chosen segments. That is how the
  Remote Island case was found. Write its output to a file: Gradle cuts off
  long printed output.
- **In game.** The `[sailing-trace]` lines are in
  `~/.local/share/bolt-launcher/.runelite/logs/client.log`, not
  `~/.runelite/logs`. They show each tick's boat tile, position within the
  tile, orientation, target point, speed and boost, and each restart with the
  route's sea points. The client runs from the plugin's shadow jar. Don't
  rebuild it while the client is open.

## Working rules for this repo

- Follow `AGENTS.md`: commit each verified change as you go, and use Java 11
  through `nix shell nixpkgs#jdk11`.
- Work in a fresh worktree next to the others in the home directory, not in
  `/tmp`, and not in the main checkout.
- Put full test suites, benchmarks and `sailingData` on cedric
  (`ssh cedric.local`).
- No AI attribution in commits or pull requests. Keep messages short and in
  plain English.
