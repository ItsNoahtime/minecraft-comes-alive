# Changes — NPC family surnames

- Added generated surnames while keeping the existing region-specific first-name pools.
- Newly initialized NPCs receive a persistent family surname.
- NPC children inherit the father's family surname; their mother is recorded with a maiden surname in the family tree.
- Female NPCs who marry take their spouse's surname while their maiden surname remains stored.
- Added backward-compatible NBT loading for the maiden-name field. Existing family-tree records without it load with an empty maiden name and are upgraded when initialized/married.

## Verification
- Source changes inspected.
- Gradle compilation could not run because the Gradle 9.6.1 distribution could not be downloaded (`services.gradle.org` DNS/network unavailable).
- In-game behavior has not been verified.

## Country-map election results panel (2026-12-21)
- Added election-result summary data to the country-map response.
- The country map now draws an always-visible Election Results panel over the map, showing saved state race results and county election summaries instead of relying only on chat announcements.
- The panel shows up to five result lines and indicates when additional races are available in the stored result set.

## Urban development request status
- The current source already simulates ownership, staffing, revenue, and operating status for detected commercial buildings through `EconomyManager`.
- Automatic village-to-town/city/metropolis growth, physical road construction, and procedural residential/commercial/skyscraper generation are **not implemented by this update**. They require a separate world-generation and settlement-expansion system; this ZIP does not claim those features are complete.
- The requested 5-wide stone-slab roads, 3-wide smooth-stone sidewalks, 3x3 interior room modules, and architecture catalogue remain pending implementation and in-game verification.

## Automatic settlement development (December 2026)
- Added server-side, persisted settlement-development stages to existing MCA villages. Growth is performed by the world simulation; the player does not place the generated structures.
- Villages with at least 8 residents can receive a town street: a five-block stone-slab carriageway with three-block smooth-stone sidewalks on each side.
- The town stage adds a compact pizzeria/commercial building using brick, terracotta, smooth stone, and a 5x5 footprint with a 3x3 interior room. A raised foundation is selected deterministically for some settlements.
- Settlements with at least 30 residents can receive a five-storey office tower. The tower uses stepped/setback geometry and 3x3 room cores, with brick, terracotta, smooth stone, and slab roofing.
- Development progress and retry timing are saved in village NBT. The generator only edits loaded chunks and requires level natural terrain across each planned footprint; it does not flatten or overwrite existing buildings.
- Generated business/tower anchor blocks are submitted to MCA's existing building scanner so existing building registration remains authoritative.
- This is an initial automatic-growth system, not a complete city planner: it currently generates one street, one pizzeria, and one office tower per settlement progression. It does not yet generate full road grids, multiple unique building catalogues, villager construction crews, or an entire metropolitan skyline.
- Gradle compilation and in-game testing were not possible in this environment because the Gradle 9.6.1 distribution could not be downloaded from services.gradle.org.

## Staged redevelopment and construction proposals
- Added persisted redevelopment proposal states to each village, with clickable approve/reject decisions and a separate rezoning approval/rejection step.
- Approved vacant parcels are fenced before site clearance; the initial plot is prepared first, then the expanded rezoned area is fenced and cleared.
- The replacement structure is placed in several timed construction phases (foundation, structural walls, upper walls, roof, and finishing) rather than appearing in one tick.
- Project state and progress are saved with the village so the process can resume after a world reload.
- Current limitation: proposals are generated for verified vacant natural parcels only. Detecting and safely demolishing arbitrary abandoned/unused existing buildings, visible worker NPC animations, machinery, rubble piles, and a varied building catalogue are not implemented yet. The current staged build is a basic shell, not a complete architectural construction simulation.

## Final settlement-generation adjustments

- Settlement road generation now checks for water in the full road corridor. When a water crossing is bounded by suitable land and is no wider than the supported span, it lays a raised stone-slab/smooth-stone bridge deck and adds stone-brick piers below the crossing. It rejects unsuitable or excessively wide crossings rather than placing a road through water.
- Automatic commercial-building and office-tower placement continues to require a level natural-land footprint; water and non-natural surfaces are rejected.
- Added `/mca-admin spawn town` and `/mca-admin spawn city` for operator testing. They generate the test road and registered building anchors ahead of the player; the city option also generates the office tower. Building scans are queued for the existing village registry.
- These commands are terrain-sensitive: they require loaded, reasonably level natural ground for the building footprints. A bridge is generated only when the road corridor has a valid land-to-land crossing.

### Remaining limitations (not claimed as complete)

- The generated settlement catalogue is still a small prototype (one road, one pizzeria-style commercial building, and one office tower), not a full town/city design catalogue or autonomous villager construction workforce.
- The 3x3 usable-room rule is present in the small building footprint, but a general multi-room/open-plan floor-plan generator with configurable shared walls, doorways, and pillars is not yet implemented.
- Redevelopment currently targets vacant natural parcels. It does not yet safely identify and gradually demolish existing abandoned buildings or show a complete rubble/debris demolition sequence.


## Election-day item cleanup
- Campaign signs are now temporary props: villagers display them during the three-day campaign window and remove them after polls close.
- Election ballots are removed from villagers’ main hands once the polls close, and any election-directed navigation is stopped at the same time.
- Cleanup also runs after reloads and outside the active campaign window, so stale signs/ballots from earlier elections are reconciled instead of remaining indefinitely.
- Unrelated off-hand items are not overwritten; only MCA campaign signs and election ballots are cleaned up.
- Compilation and in-game verification remain pending.

## Family surname compilation fix
- Corrected the reciprocal spouse-surname update to pass the current person's live `Entity` to `applyFamilySurname`, rather than passing the `EntityRelationship` interface itself.
- Preserves the maiden-name behavior while fixing the reported incompatible-types compiler error.

## Natural towns and cities
- Fixed settlement generation failing on flat land: chunk-loaded checks were passing block coordinates as chunk coordinates.
- Towns and cities now appear as you explore the Overworld (`naturalSettlements`, `settlementSpacing` in the config).
- Roads follow hills, each building gets a level foundation, and roads bridge water.
- Added designs for all 36 placeable building types. A large enough city site receives all of them; a town receives a mix.
- Settlements are placed at runtime while you explore, so `/locate` does not list them.
- Designs were checked against a simulation of the building scanner. A full Gradle build and in-game test are still pending.

## Modern industrial update
- Roads: five-slab main carriageways and three-slab side streets, with smooth stone sidewalks one to three blocks wide and street lamps.
- Buildings restyled with concrete, brick, deepslate and ribbon windows.
- Added gas station, fast food restaurant, shopping center, warehouse, factory, apartment block and parking lot.
- Applies to newly generated settlements only.
- Furnished interiors: booths, counters, kitchens, shop shelves, checkouts, desks and living rooms. New settlements only.
