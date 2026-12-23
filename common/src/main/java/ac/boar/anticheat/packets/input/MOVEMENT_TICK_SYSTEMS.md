# The movement tick: Boar steps and client systems

`AuthInputPackets` runs the tick of one `PlayerAuthInput` as one ordered list (`TickSystems`). This table gives each step, the client system that it copies, and the function that registers that system in the client. The addresses are from the decomp of `minecraft-edu-arm64` 1.26.30.1.

"Boar" in the client column means that the step is Boar's own. The client has no such system. These steps are lag compensation, checks, retries, the trace and the judge.

The CMC column tells whether the client registers the system with the category `UsedInClientMovementCorrections`, for example through `IEntitySystems::registerTickingSystem<GameSystemCategory, UsedInServerPlayerMovement, UsedInClientMovementCorrections, EditorSystemCategory>` 10163fe44. On a correction, the client runs only the systems with this category again (`RewindSimulation::handleAdvanceAndRewind` 105bd5da8).

R marks a step with Boar's category `RERUN_BY_RETRY`. `SpinHitRetry`, `CollisionRetry`, `BoatTopRetry` and `EarlyVelocityRetry` run only the R steps again. This is not the client's CMC set: the retries keep the input of the first run, so they do not run the input steps again.

## The steps of one input

| # | Boar step | Code | Client system | Registered in | CMC |
| --- | --- | --- | --- | --- | --- |
| 1 | `Boar: ItemInUse.preTick` | `PlayerItemInUse.preTick` | Boar | | |
| 2 | `MovementInputSystems` | `LegacyAuthInputPackets.processAuthInput` | `CurrentSwimAmountSystem`; `ClientInputUpdateSystem` and `SneakingSystem` for the sneak slowdown; the trigger systems (`IntentSprintTriggerSystem`, `ActionSprintTriggerSystem`, `SwimTriggerSystem`, `FlyTriggerActionSystem`, `StartGlidingActionServerSystem`, `StopGlidingActionServerSystem`, `SneakTriggerActionSystem`); `UpdateHorizontalPoseSystem`; `VanillaOffsetSystem` | `registerActorMovementTickSystems` 101612d14 (`CurrentSwimAmountSystem`); `registerMovementInputSystems` 1015f4928 (the others) | yes |
| 3 | `Boar: ack debug` | debug log | Boar | | |
| 4 | `InitialTickFilterSystem::ValidChunkFilter` | `insideUnloadedChunk` | `InitialTickFilterSystem::ValidChunkFilter` (the name string at 10d6a2912; the entity tick `validChunkFilterTickEntity` 104a540bc) | `registerActorMovementTickSystems` 101612d14 | yes |
| 5 | `Boar: MovementTrace.begin` | `MovementTrace.begin` | Boar | | |
| 6 | `Boar: Reach.validatePending` | `Reach.validatePending` | Boar | | |
| 7 | `Boar: BoarPlayer.tick, with TickMobEffectsSystem` | `BoarPlayer.tick` | `TickMobEffectsSystem` for the effects; Boar for the remote actors | `TickMobEffectsSystem::registerSystems` 1051dc17c | yes |
| 8 | `VehicleManagementSystems` | the ride and dismount code of `AuthInputPackets` | `TryExitVehicleSystem` and `ExitVehicleCleanupSystem`; `ExitVehicleSystem` and the other StopRiding systems | `registerActorNormalTickSystems` 101603b70 (the first two); `registerVehicleManagementSystems` 10160c62c (the others) | yes for the first two; no for `ExitVehicleSystem` and most StopRiding systems |
| 9 | `Boar: follower histories` | `BoarPlayer.tickFollowerHistories` | Boar; `BoatMoveFrictionSystem` for the ticks under water of the boats this player does not steer | `BoatMove::registerMoveIntentSystems` 105b37620 | yes (`BoatMoveFrictionSystem`) |
| 10 | `Boar: path of the input` | vehicle, bed, teleport, seat, dead, loading screen, unloaded chunk, exempt, immobile (NO_AI), or prediction | Boar. The dead, loading screen and immobile paths copy `MobTravelImmobileFilterSystem` and `ImmobileSystem`. | `registerActorAiStepSystems` 1015fc6a4 (`MobTravelImmobileFilterSystem`, `ImmobileSystem`) | yes (`ImmobileSystem`) |
| 11 R | `Boar: start velocity` | `PredictionRunner.findBestTickStartVelocity` | Boar | | |
| 12 R | `ActorNormalTickSystems` | `PredictionRunner.tick`, which runs `PlayerTicker.tick` (next table) | The water sensing, AI step, travel and move systems | `registerActorNormalTickSystems` 101603b70 | see the next table |
| 13 R | `MoveTowardsClosestSpaceSystem` | `MoveTowardsClosestSpaceSystem.tick` | `MoveTowardsClosestSpaceSystem` | `registerActorMovementTickSystems` 101612d14 | yes |
| 14 R | `BlockClimberSystem` | `BlockClimberSystem.tick`, the flags for scaffolding and powder snow at and under the feet | `BlockClimberSystem` | `registerActorMovementTickSystems` 101612d14 | yes |
| 15 R | `Boar: prediction result` | `PredictionRunner.storeResult` | Boar | | |
| 16 | `Boar: SpinHitRetry` | `SpinHitRetry.attempt` | Boar | | |
| 17 | `Boar: CollisionRetry` | `CollisionRetry.attempt` | Boar | | |
| 18 | `Boar: BoatTopRetry` | `BoatTopRetry.attempt` | Boar | | |
| 19 | `Boar: EarlyVelocityRetry` | `EarlyVelocityRetry.attempt` | Boar | | |
| 20 | `LocalPlayer::aiStep, the stop of a flight that landed` | `LivingTicker.stopFlightOnLanding` | `LocalPlayer::aiStep` | | |
| 21 | `Boar: Prediction.onPredictedInput` | `PredictionRunner.capturePrediction`, `Prediction.onPredictedInput` | Boar | | |
| 22 | `Boar: chunks after the move` | `insideUnloadedChunk`, `cleanChunksAtPlayerPosition` | Boar | | |
| 23 | `TickMovementEffectsSystem, then Boar: the judge` | `LegacyAuthInputPackets.doPostPrediction` | `TickMovementEffectsSystem` for the glide boost (`BoarPlayer.postTick`); Boar for the offset, the checks and the accept | `TickMovementEffectsSystem::registerSystems` 1051dcf50 | yes |

Steps 11 to 19 and step 21 run only on the prediction path, but step 14 runs on every path with the player's column loaded, and step 12 takes the start and the stop of a riptide spin on the other paths too (`LivingTicker.takeSpinAttack`). A step that ends the tick (the dismount teleport wait in step 8, the bed in step 10) skips the steps after it.

## Inside step 12: PlayerTicker.tick

These are calls inside the tickers and the engines, in the order they run. They are not entries of the list yet.

| Boar code | Client system | Registered in | CMC |
| --- | --- | --- | --- |
| `EntityTicker.updateWaterState` | `LiquidBlocksFetch`, `InWaterSensingSystem` | `registerActorNormalTickSystems` 101603b70 | yes |
| `EntityTicker.updateHeadInWater` | `UnderWaterSensingSystem` | `registerActorNormalTickSystems` 101603b70 | yes |
| `EntityTicker.updateSwimming` | Boar. No client system found by name. | | |
| `LivingTicker.tick`, the riptide start and end | `SpinAttackSystem` | `registerMovementInputSystems` 1015f4928 | mixed: yes for the start, after-damage and cleanup systems; no for fetching and damaging the nearby mobs |
| `PlayerTicker.aiStep`, the sink when sneaking in water | `WaterSinkInputSystem` | `registerMovementInputSystems` 1015f4928 | yes |
| `PlayerTicker.applyInput`, the sneak slowdown | `ClientInputUpdateSystem`, then `SneakingSystem` for the multiplier of the next tick | `registerMovementInputSystems` 1015f4928 | yes |
| `PlayerTicker.applyInput`, the item use slowdown | `ItemUseSlowdownApplySystem` | `registerMovementInputSystems` 1015f4928 | yes |
| `LivingTicker.aiStep`, the sneak down through scaffolding and powder snow | `ScaffoldingActionSystem` | `registerMovementInputSystems` 1015f4928 | yes |
| `LivingTicker.aiStep`, the jump | `MobJumpSystem`, `MobJumpFromGroundSystem` | `registerActorAiStepSystems` 1015fc6a4 | yes |
| `DepenetrationComponent.removeSeparatedOneWayBoxes` | `UpdateOnewayCollisionsSystem` | `UpdateOnewayCollisionsSystem::registerSystems` 105b3b3b0 | yes |
| `PlayerTicker.swimControl` | `PlayerBoundingBoxStateUpdateSystem` for the block at the eyes, `SwimControlSystem` | `registerMovementInputSystems` 1015f4928, `registerActorAiStepSystems` 1015fc6a4 | yes |
| The engines' `travel` | `GroundTravelTypeSystem`, `WaterTravelSystem`, `LavaTravelSystem`, `GlideMoveSystem` | `registerActorTravelSystems` 1015ef09c | yes |
| `EntityTicker.doSelfMove` and `Collider` | `SneakMovementSystem`, `ConfigureDepenetration`, `ActorMoveSystem`, `UpdateDepenetration`, `AutoStepFilterSystem`, `AutoStepSystem`, `FinalizeMoveSystem` | `registerActorMoveSystems` 1015eb900 | yes |
| `EntityTicker.restituteMovementAfterCollisions` | `ComputeEntityRestitutionSystem`, `ComputeBlockRestitutionSystem`, `RequestGravityCorrectionSystem`, `ResetHorizontalVelocitySystem`, `ResetVerticalVelocitySystem`, `ApplyRestitutionSystem` | `registerActorMoveSystems` 1015eb900 | yes |
| `FallDistanceComponent.move` | `CheckFallDamageSystem` | `registerActorMoveSystems` 1015eb900 | no |
| The engines' `finalizeMovement` | Not confirmed by name in the registration functions. | | |
| `LivingTicker.applyEffectsFromBlocks` | The entity inside systems | `registerEntityInsideSystems` 101610390 | mixed: yes for `EntityInsideSystem` and the block slowdown systems; no for `InsideGenericBlockSystem`, the sweet berry bush, honey and end portal systems |

The other steps of `aiStep` (the clamp of a very small velocity and the stop of a glide on the ground) have no client system that was found by name.

## Where Boar's order differs from the client's

Boar keeps its own order in these places:

- **The input systems run before the water sensing.** The client runs `LiquidBlocksFetch`, `InWaterSensingSystem` and `UnderWaterSensingSystem` in the normal tick before the AI step, and the AI step runs `registerMovementInputSystems`. Boar runs step 2 before step 12, which senses the water.
- **The effects tick before the move.** The client registers `TickMobEffectsSystem` after `registerActorNormalTickSystems`. Boar counts the effect times down in step 7, before the move.
- **The chunk filter runs after the input.** The client registers `InitialTickFilterSystem::ValidChunkFilter` first. Boar runs it as step 4, after step 2.
- **The entity inside systems run inside the AI step.** The client registers `registerEntityInsideSystems` after the normal tick. Boar runs `applyEffectsFromBlocks` after the travel in the same `aiStep`.
