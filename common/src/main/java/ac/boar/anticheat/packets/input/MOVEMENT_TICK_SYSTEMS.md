# The movement tick: Boar steps and client systems

`AuthInputPackets` runs the tick of one `PlayerAuthInput` as one ordered list (`TickSystems`). This table gives each step, the client system that it copies, and the function that registers that system in the client. The addresses are from the decomp of `minecraft-edu-arm64` 1.26.30.1.

"Boar" in the client column means that the step is Boar's own. The client has no such system. These steps are lag compensation, checks, retries, the trace and the judge.

The CMC column tells whether the client registers the system with the category `UsedInClientMovementCorrections`, for example through `IEntitySystems::registerTickingSystem<GameSystemCategory, UsedInServerPlayerMovement, UsedInClientMovementCorrections, EditorSystemCategory>` 10163fe44. On a correction, the client runs only the systems with this category again (`RewindSimulation::handleAdvanceAndRewind` 105bd5da8).

R marks a step with Boar's category `RERUN_BY_RETRY`. `SpinHitRetry`, `DolphinBoost.retry`, `CollisionRetry`, `BoatTopRetry` and `EarlyVelocityRetry` run only the R steps again. This is not the client's CMC set: the retries keep the input of the first run, so they do not run the input steps again.

## The steps of one input

| # | Boar step | Code | Client system | Registered in | CMC |
| --- | --- | --- | --- | --- | --- |
| 1 | `Boar: ItemInUse.preTick` | `PlayerItemInUse.preTick` | Boar | | |
| 2 | `Player::normalTick, the sleep` | `PlayerSleep.tick` | The sleep part of `Player::normalTick` 1094454cc, which runs before the movement systems of the tick | | |
| 3 | `MovementInputSystems` | `LegacyAuthInputPackets.processAuthInput` | `CurrentSwimAmountSystem`; `ClientInputUpdateSystem` and `SneakingSystem` for the sneak slowdown; the trigger systems (`IntentSprintTriggerSystem`, `ActionSprintTriggerSystem`, `SwimTriggerSystem`, `FlyTriggerActionSystem`, `StartGlidingActionServerSystem`, `StopGlidingActionServerSystem`, `SneakTriggerActionSystem`); `UpdateHorizontalPoseSystem`; `VanillaOffsetSystem` | `registerActorMovementTickSystems` 101612d14 (`CurrentSwimAmountSystem`); `registerMovementInputSystems` 1015f4928 (the others) | yes |
| 4 | `Boar: ack debug` | debug log | Boar | | |
| 5 | `InitialTickFilterSystem::ValidChunkFilter` | `insideUnloadedChunk` | `InitialTickFilterSystem::ValidChunkFilter` (the name string at 10d6a2912; the entity tick `validChunkFilterTickEntity` 104a540bc) | `registerActorMovementTickSystems` 101612d14 | yes |
| 6 | `Boar: MovementTrace.begin` | `MovementTrace.begin` | Boar | | |
| 7 | `Boar: Reach.validatePending` | `Reach.validatePending` | Boar | | |
| 8 | `Boar: BoarPlayer.tick` | `BoarPlayer.tick` | Boar, for the remote actors | | |
| 9 | `VehicleManagementSystems` | the ride and dismount code of `AuthInputPackets` | `TryExitVehicleSystem` and `ExitVehicleCleanupSystem`; `ExitVehicleSystem` and the other StopRiding systems | `registerActorNormalTickSystems` 101603b70 (the first two); `registerVehicleManagementSystems` 10160c62c (the others) | yes for the first two; no for `ExitVehicleSystem` and most StopRiding systems |
| 10 | `Boar: follower histories, then DolphinBoostSystem` | `BoarPlayer.tickFollowerHistories`, `DolphinBoost.tick` | Boar; `BoatMoveFrictionSystem` for the ticks under water of the boats this player does not steer; `DolphinBoostSystem` for the search of a dolphin | `BoatMove::registerMoveIntentSystems` 105b37620, `DolphinBoostSystem::registerSystems` 105147e6c | yes (`BoatMoveFrictionSystem`, `DolphinBoostSystem`) |
| 11 | `Boar: path of the input` | vehicle, teleport, seat, loading screen, unloaded chunk, the inputs from the end of a loading screen to the client's first movement tick, exempt, immobile (dead, NO_AI or a sleep), or prediction | Boar. The loading screen path copies `SkipMovementTickOnEntitiesWithComponentSystem`, and the immobile path `MobTravelImmobileFilterSystem` and `ImmobileSystem`. | `registerActorAiStepSystems` 1015fc6a4 (`MobTravelImmobileFilterSystem`, `ImmobileSystem`), `SkipMovementTickOnEntitiesWithComponentSystem` 101670280 | yes (`ImmobileSystem`) |
| 12 R | `Boar: start velocity` | `PredictionRunner.findBestTickStartVelocity` | Boar | | |
| 13 R | `ActorNormalTickSystems` | `PredictionRunner.tick`, which runs `PlayerTicker.tick` (next table) | The water sensing, AI step, travel and move systems | `registerActorNormalTickSystems` 101603b70 | see the next table |
| 14 R | `EntityInsideSystem` | `EntityInsideSystem.tick` | The entity inside systems | `registerEntityInsideSystems` 101610390 | mixed: yes for `EntityInsideSystem` and the block slowdown systems; no for `InsideGenericBlockSystem`, the sweet berry bush, honey and end portal systems |
| 15 R | `MoveTowardsClosestSpaceSystem` | `MoveTowardsClosestSpaceSystem.tick` | `MoveTowardsClosestSpaceSystem` | `registerActorMovementTickSystems` 101612d14 | yes |
| 16 R | `BlockClimberSystem` | `BlockClimberSystem.tick`, the flags for scaffolding and powder snow at and under the feet | `BlockClimberSystem` | `registerActorMovementTickSystems` 101612d14 | yes |
| 17 R | `BlockPosNotificationSystem` | `BlockPosNotificationSystem.tick`, the slowdown of the honey or slime the player stands on | `BlockPosTrackerSystem`, `BlockPosNotificationSystem` | `registerBlockPosTrackerSystems` 1015e7eec | mixed: yes for `BlockPosNotificationSystem`, no for `BlockPosTrackerSystem` |
| 18 R | `Boar: prediction result` | `PredictionRunner.storeResult` | Boar | | |
| 19 | `Boar: SpinHitRetry` | `SpinHitRetry.attempt` | Boar | | |
| 20 | `Boar: DolphinBoost.retry` | `DolphinBoost.retry` | Boar | | |
| 21 | `Boar: CollisionRetry` | `CollisionRetry.attempt` | Boar | | |
| 22 | `Boar: BoatTopRetry` | `BoatTopRetry.attempt` | Boar | | |
| 23 | `Boar: EarlyVelocityRetry` | `EarlyVelocityRetry.attempt` | Boar | | |
| 24 | `LocalPlayer::aiStep, the stop of a flight that landed` | `LivingTicker.stopFlightOnLanding` | `LocalPlayer::aiStep` | | |
| 25 | `Boar: Prediction.onPredictedInput` | `PredictionRunner.capturePrediction`, `Prediction.onPredictedInput` | Boar | | |
| 26 | `Boar: chunks after the move` | `insideUnloadedChunk`, `cleanChunksAtPlayerPosition` | Boar | | |
| 27 | `TickMovementEffectsSystem, then Boar: the judge` | `LegacyAuthInputPackets.doPostPrediction` | `TickMovementEffectsSystem` for the glide, geyser and dolphin boosts (`BoarPlayer.postTick`); Boar for the offset, the checks and the accept | `TickMovementEffectsSystem::registerSystems` 1051dcf50 | yes |
| 28 | `TickMobEffectsSystem` | `BoarPlayer.tickEffects` | `TickMobEffectsSystem` | `TickMobEffectsSystem::registerSystems` 1051dc17c | yes |

Steps 12 to 23 and step 25 run only on the prediction path, but steps 14 and 17 run on every path with the player's column loaded, but not from the start of a loading screen to the client's first movement tick after it (a rider keeps its velocity), step 16 on every path with that column loaded, and step 13 takes the start and the stop of a riptide spin on the other paths too (`LivingTicker.takeSpinAttack`). A step that ends the tick (the dismount teleport wait in step 9) skips the steps after it, but counts the effects itself. For a teleport that the client took on a held input, step 9 also runs steps 14, 16 and 17.

## Inside step 13: PlayerTicker.tick

These are calls inside the tickers and the engines, in the order they run. They are not entries of the list yet.

| Boar code | Client system | Registered in | CMC |
| --- | --- | --- | --- |
| `EntityTicker.updateWaterState` | `LiquidBlocksFetch`, `InWaterSensingSystem` | `registerActorNormalTickSystems` 101603b70 | yes |
| `EntityTicker.updateHeadInWater` | `UnderWaterSensingSystem` | `registerActorNormalTickSystems` 101603b70 | yes |
| `EntityTicker.updateSwimming`, the end of a swim out of the water | `SwimTriggerSystem` | `registerMovementInputSystems` 1015f4928 | |
| `LivingTicker.tick`, the riptide start and end | `SpinAttackSystem` | `registerMovementInputSystems` 1015f4928 | mixed: yes for the start, after-damage and cleanup systems; no for fetching and damaging the nearby mobs |
| `PlayerTicker.aiStep`, the sink when sneaking in water | `WaterSinkInputSystem` | `registerMovementInputSystems` 1015f4928 | yes |
| `PlayerTicker.applyInput`, the sneak slowdown | `ClientInputUpdateSystem`, then `SneakingSystem` for the multiplier of the next tick | `registerMovementInputSystems` 1015f4928 | yes |
| `PlayerTicker.applyInput`, the item use slowdown | `ItemUseSlowdownApplySystem` | `registerMovementInputSystems` 1015f4928 | yes |
| `LivingTicker.aiStep`, the end of a glide on the ground or without an elytra | `StopGlidingIntentSystem` | `registerMovementInputSystems` 1015f4928 | yes |
| `LivingTicker.aiStep`, the sneak down through scaffolding and powder snow | `ScaffoldingActionSystem` | `registerMovementInputSystems` 1015f4928 | yes |
| `LivingTicker.aiStep`, the jump | `MobJumpSystem`, `MobJumpFromGroundSystem` | `registerActorAiStepSystems` 1015fc6a4 | yes |
| `DepenetrationComponent.removeSeparatedOneWayBoxes` | `UpdateOnewayCollisionsSystem` | `UpdateOnewayCollisionsSystem::registerSystems` 105b3b3b0 | yes |
| `PlayerTicker.swimControl` | `PlayerBoundingBoxStateUpdateSystem` for the block at the eyes, `SwimControlSystem` | `registerMovementInputSystems` 1015f4928, `registerActorAiStepSystems` 1015fc6a4 | yes |
| The engines' `travel` | `GroundTravelTypeSystem`, `WaterTravelSystem`, `LavaTravelSystem`, `GlideMoveSystem` | `registerActorTravelSystems` 1015ef09c | yes |
| `EntityTicker.doSelfMove` and `Collider` | `SneakMovementSystem`, `ConfigureDepenetration`, `ActorMoveSystem`, `UpdateDepenetration`, `AutoStepFilterSystem`, `AutoStepSystem`, `FinalizeMoveSystem` | `registerActorMoveSystems` 1015eb900 | yes |
| `EntityTicker.restituteMovementAfterCollisions` | `ComputeEntityRestitutionSystem`, `ComputeBlockRestitutionSystem`, `RequestGravityCorrectionSystem`, `ResetHorizontalVelocitySystem`, `ResetVerticalVelocitySystem`, `ApplyRestitutionSystem` | `registerActorMoveSystems` 1015eb900 | yes |
| `FallDistanceComponent.move` | `CheckFallDamageSystem` | `registerActorMoveSystems` 1015eb900 | no |
| The engines' `finalizeMovement` | In this order: `MobMovementClimb`, the liquid drag of `MobMovementDrag`, `MobMovementLevitate`, `MobMovementGravity`, the other drags of `MobMovementDrag`, `MobMovementFriction`, `MobMovementClimbOutOfLiquid` | `registerActorTravelSystems` 1015ef09c | yes |
| `GeyserBoost.push` | `LevelChunkTickingSystem` for the effect, `GeyserBoostSystem` | `registerVanillaClientTickingSystems` 10161835c, `registerActorTravelSystems` 1015ef09c | mixed: no for the effect, yes for the push |

The clamp of a very small velocity in `aiStep` has no client system that was found by name.

## Where Boar's order differs from the client's

Boar keeps its own order in these places:

- **The input systems run before the water sensing.** The client runs `LiquidBlocksFetch`, `InWaterSensingSystem` and `UnderWaterSensingSystem` in the normal tick before the AI step, and the AI step runs `registerMovementInputSystems`. Boar runs step 3 before step 13, which senses the water.
- **The effects tick last.** The client registers `TickMobEffectsSystem` just before `TickMovementEffectsSystem`. Boar counts the effect times after the judge, in step 28.
- **The chunk filter runs after the input.** The client registers `InitialTickFilterSystem::ValidChunkFilter` first. Boar runs it as step 5, after step 3.
- **A geyser gives its effect after the move.** The client's block gives it before the movement tick. `GeyserBoost` gives it together with the push, from the box at the start of the tick.
