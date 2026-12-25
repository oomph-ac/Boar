# The movement tick: Boar steps and client systems

`AuthInputPackets` runs the tick of one `PlayerAuthInput` as one ordered list (`TickSystems`). This table gives each step, the client system that it copies, and the function that registers that system in the client. The addresses are from the decomp of `minecraft-edu-arm64` 1.26.30.1.

"Boar" in the client column means that the step is Boar's own. The client has no such system. These steps are lag compensation, checks, retries, the trace and the judge.

The CMC column tells whether the client registers the system with the category `UsedInClientMovementCorrections`, for example through `IEntitySystems::registerTickingSystem<GameSystemCategory, UsedInServerPlayerMovement, UsedInClientMovementCorrections, EditorSystemCategory>` 10163fe44. On a correction, the client runs only the systems with this category again (`RewindSimulation::handleAdvanceAndRewind` 105bd5da8).

R marks a step with Boar's category `RERUN_BY_RETRY`. `SpinHitRetry`, `DolphinBoost.retry`, `CollisionRetry`, `BoatTopRetry` and `EarlyVelocityRetry` run only the R steps again. This is not the client's CMC set: the retries keep the input of the first run, so they do not run the input steps again.

## The steps of one input

| # | Boar step | Code | Client system | Registered in | CMC |
| --- | --- | --- | --- | --- | --- |
| 1 | `ActorLinkSystem` | `VehiclePackets.applyLink`, `StaticSeatTracker.acknowledge`: the links that the client has since its last tick | `ActorLinkSystem` 10506da90 | | |
| 2 | `Boar: ItemInUse.preTick` | `PlayerItemInUse.preTick` | Boar | | |
| 3 | `Player::normalTick, the sleep` | `PlayerSleep.tick` | The sleep part of `Player::normalTick` 1094454cc, which runs before the movement systems of the tick | | |
| 4 | `Boar: the input of the packet` | `MovementInputSystems.readInput` | Boar | | |
| 5 | `CurrentSwimAmountSystem` | `MovementInputSystems.currentSwimAmount` | `CurrentSwimAmountSystem` | `registerActorMovementTickSystems` 101612d14 | yes |
| 6 | `ClientInputUpdateSystem` | `MovementInputSystems.sneaking` | `ClientInputUpdateSystem`, the sneak slowdown, and `SneakingSystem` for the multiplier of the next tick | `registerMovementInputSystems` 1015f4928 | yes |
| 7 | `SpinAttackSystem` | `MovementInputSystems.spinAttack` | `SpinAttackSystem`, the start and the stop that the packet names. Step 31 moves the player | `registerMovementInputSystems` 1015f4928 | yes |
| 8 | `Boar: START_USING_ITEM` | `MovementInputSystems.itemUse` | Boar | | |
| 9 | `SprintTriggerSystem` | `MovementInputSystems.sprintTrigger` | `SetRequestSprintTriggerSystem`, `IntentSprintTriggerSystem`, `ActionSprintTriggerSystem` | `registerMovementInputSystems` 1015f4928 | yes |
| 10 | `Boar: the sprint after the server stopped it` | `MovementInputSystems.sprintAfterServerStop` | Boar | | |
| 11 | `SprintTriggerSystem, the stop` | `MovementInputSystems.stopSprintWithoutForward` | `IntentSprintTriggerSystem` | `registerMovementInputSystems` 1015f4928 | yes |
| 12 | `FlyTriggerSystem` | `MovementInputSystems.flyTrigger` | `FlyTriggerIntentSystem`, `FlyTriggerActionSystem` | `registerMovementInputSystems` 1015f4928 | yes |
| 13 | `GlideTriggerSystem` | `MovementInputSystems.glideTrigger` | `StartGlidingIntentSystem`, `StartGlidingActionClientSystem`, `StopGlidingActionClientSystem` | `registerMovementInputSystems` 1015f4928 | yes |
| 14 | `StopGlidingIntentSystem` | `MovementInputSystems.stopGliding` | `StopGlidingIntentSystem` | `registerMovementInputSystems` 1015f4928 | yes |
| 15 | `SneakTriggerSystem` | `MovementInputSystems.sneakTrigger` | The start of `SwimTriggerSystem`, `SneakTriggerIntentSystem`, and `SneakTriggerActionSystem`, which sets the sneak, the swim and the crawl flag | `registerMovementInputSystems` 1015f4928 | yes |
| 16 | `UpdateHorizontalPoseSystem, VanillaOffsetSystem` | `MovementInputSystems.vanillaOffset` | `UpdateHorizontalPoseSystem`, `VanillaOffsetSystem` | `registerMovementInputSystems` 1015f4928 | yes |
| 17 | `Boar: the claim of the packet` | `MovementInputSystems.takeClaim` | Boar | | |
| 18 | `Boar: ack debug` | debug log | Boar | | |
| 19 | `InitialTickFilterSystem::ValidChunkFilter` | `insideUnloadedChunk` | `InitialTickFilterSystem::ValidChunkFilter` (the name string at 10d6a2912; the entity tick `validChunkFilterTickEntity` 104a540bc) | `registerActorMovementTickSystems` 101612d14 | yes |
| 20 | `Boar: MovementTrace.begin` | `MovementTrace.begin` | Boar | | |
| 21 | `Boar: Reach.validatePending` | `Reach.validatePending` | Boar | | |
| 22 | `Boar: BoarPlayer.tick` | `BoarPlayer.tick` | Boar, for the remote actors | | |
| 23 | `VehicleManagementSystems` | the ride and dismount code of `AuthInputPackets` | `TryExitVehicleSystem` and `ExitVehicleCleanupSystem`; `ExitVehicleSystem` and the other StopRiding systems | `registerActorNormalTickSystems` 101603b70 (the first two); `registerVehicleManagementSystems` 10160c62c (the others) | yes for the first two; no for `ExitVehicleSystem` and most StopRiding systems |
| 24 | `Boar: follower histories, then DolphinBoostSystem` | `BoarPlayer.tickFollowerHistories`, `DolphinBoost.tick` | Boar; `BoatMoveFrictionSystem` for the ticks under water of the boats this player does not steer; `DolphinBoostSystem` for the search of a dolphin | `BoatMove::registerMoveIntentSystems` 105b37620, `DolphinBoostSystem::registerSystems` 105147e6c | yes (`BoatMoveFrictionSystem`, `DolphinBoostSystem`) |
| 25 | `Boar: path of the input` | vehicle, teleport, seat, loading screen, unloaded chunk, the inputs from the end of a loading screen to the client's first movement tick, exempt, immobile (dead, NO_AI or a sleep), or prediction | Boar. The loading screen path copies `SkipMovementTickOnEntitiesWithComponentSystem`, and the immobile path `MobTravelImmobileFilterSystem` and `ImmobileSystem`. | `registerActorAiStepSystems` 1015fc6a4 (`MobTravelImmobileFilterSystem`, `ImmobileSystem`), `SkipMovementTickOnEntitiesWithComponentSystem` 101670280 | yes (`ImmobileSystem`) |
| 26 R | `Boar: start velocity` | `PredictionRunner.findBestTickStartVelocity` | Boar | | |
| 27 R | `LiquidBlocksFetch, InWaterSensingSystem` | `LiquidPhysicsSystem.senseWater` | `LiquidBlocksFetch`, `InWaterSensingSystem` | `registerActorNormalTickSystems` 101603b70 | yes |
| 28 R | `UnderWaterSensingSystem` | `LiquidPhysicsSystem.senseEyes` | `UnderWaterSensingSystem` | `registerActorNormalTickSystems` 101603b70 | yes |
| 29 R | `Boar: the end of a swim out of the water` | `PlayerMoveSystems.endSwimOutOfWater` | The stop of `SwimTriggerSystem` | `registerMovementInputSystems` 1015f4928 | yes |
| 30 R | `ClientInputUpdateSystem, the move vector` | `PlayerMoveSystems.slowInput` | `ClientInputUpdateSystem`, the slowdown of a player that sneaks or crawls | `registerMovementInputSystems` 1015f4928 | yes |
| 31 R | `SpinAttackSystem, the launch and the end` | `SpinAttackSystem.tick` | `SpinAttackSystem` | `registerMovementInputSystems` 1015f4928 | mixed: yes for the start, after-damage and cleanup systems; no for fetching and damaging the nearby mobs |
| 32 R | `ItemUseSlowdownApplySystem` | `PlayerMoveSystems.slowInputByItemUse` | `ItemUseSlowdownApplySystem` | `registerMovementInputSystems` 1015f4928 | yes |
| 33 R | `VerticalFlySpeedControlSystem` | `PlayerMoveSystems.controlVerticalFlySpeed` | `VerticalFlySpeedControlSystem` | `registerMovementInputSystems` 1015f4928 | yes |
| 34 R | `WaterSinkInputSystem` | `PlayerMoveSystems.sinkInWater` | `WaterSinkInputSystem` | `registerMovementInputSystems` 1015f4928 | yes |
| 35 R | `ScaffoldingActionSystem` | `ScaffoldingActionSystem.tick` | `ScaffoldingActionSystem` | `registerMovementInputSystems` 1015f4928 | yes |
| 36 R | `MobJumpSystem` | `PlayerMoveSystems.jump`, `BoarPlayer.jump` | `MobJumpSystem`, `MobJumpFromGroundSystem` | `registerActorAiStepSystems` 1015fc6a4 | yes |
| 37 R | `SwimControlSystem` | `SwimControlSystem.tick` | `PlayerBoundingBoxStateUpdateSystem` for the block at the eyes, `SwimControlSystem` | `registerMovementInputSystems` 1015f4928, `registerActorAiStepSystems` 1015fc6a4 | yes |
| 38 R | `UpdateOnewayCollisionsSystem` | `DepenetrationComponent.removeSeparatedOneWayBoxes` | `UpdateOnewayCollisionsSystem` | `UpdateOnewayCollisionsSystem::registerSystems` 105b3b3b0 | yes |
| 39 R | `ActorTravelSystems` | `PlayerMoveSystems.travel`, the engines' `travel` | `GroundTravelTypeSystem`, `WaterTravelSystem`, `LavaTravelSystem`, `GlideMoveSystem` | `registerActorTravelSystems` 1015ef09c | yes |
| 40 R | `ActorMoveSystem` | `ActorMoveSystem.move` and `Collider` | `SneakMovementSystem`, `ConfigureDepenetration`, `ActorMoveSystem`, `UpdateDepenetration`, `AutoStepFilterSystem`, `AutoStepSystem`, `FinalizeMoveSystem`; `ComputeEntityRestitutionSystem`, `ComputeBlockRestitutionSystem`, `RequestGravityCorrectionSystem`, `ResetHorizontalVelocitySystem`, `ResetVerticalVelocitySystem`, `ApplyRestitutionSystem`; `CheckFallDamageSystem` for the fall distance | `registerActorMoveSystems` 1015eb900 | mixed: no for `CheckFallDamageSystem`, yes for the others |
| 41 R | `MobMovementClimb to MobMovementFriction` | `PlayerMoveSystems.applyDragAndGravity`, the engines' `finalizeMovement` | In this order: `MobMovementClimb`, the liquid drag of `MobMovementDrag`, `MobMovementLevitate`, `MobMovementGravity`, the other drags of `MobMovementDrag`, `MobMovementFriction` | `registerActorTravelSystems` 1015ef09c | yes |
| 42 R | `MobMovementClimbOutOfLiquid` | `PlayerMoveSystems.climbOutOfLiquid` | `MobMovementClimbOutOfLiquid` | `registerActorTravelSystems` 1015ef09c | yes |
| 43 R | `GeyserBoostSystem` | `GeyserBoost.push` | `LevelChunkTickingSystem` for the effect, `GeyserBoostSystem` | `registerVanillaClientTickingSystems` 10161835c, `registerActorTravelSystems` 1015ef09c | mixed: no for the effect, yes for the push |
| 44 R | `Boar: the drawn place of an exit` | `ExitVehicleSystem.takeDrawnPlace` | Boar | | |
| 45 R | `EntityInsideSystem` | `EntityInsideSystem.tick` | The entity inside systems | `registerEntityInsideSystems` 101610390 | mixed: yes for `EntityInsideSystem` and the block slowdown systems; no for `InsideGenericBlockSystem`, the sweet berry bush, honey and end portal systems |
| 46 R | `MoveTowardsClosestSpaceSystem` | `MoveTowardsClosestSpaceSystem.tick` | `MoveTowardsClosestSpaceSystem` | `registerActorMovementTickSystems` 101612d14 | yes |
| 47 R | `BlockClimberSystem` | `BlockClimberSystem.tick`, the flags for scaffolding and powder snow at and under the feet | `BlockClimberSystem` | `registerActorMovementTickSystems` 101612d14 | yes |
| 48 R | `BlockPosNotificationSystem` | `BlockPosNotificationSystem.tick`, the slowdown of the honey or slime the player stands on | `BlockPosTrackerSystem`, `BlockPosNotificationSystem` | `registerBlockPosTrackerSystems` 1015e7eec | mixed: yes for `BlockPosNotificationSystem`, no for `BlockPosTrackerSystem` |
| 49 R | `Boar: prediction result` | `PredictionRunner.storeResult` | Boar | | |
| 50 | `Boar: SpinHitRetry` | `SpinHitRetry.attempt` | Boar | | |
| 51 | `Boar: DolphinBoost.retry` | `DolphinBoost.retry` | Boar | | |
| 52 | `Boar: CollisionRetry` | `CollisionRetry.attempt` | Boar | | |
| 53 | `Boar: BoatTopRetry` | `BoatTopRetry.attempt` | Boar | | |
| 54 | `Boar: EarlyVelocityRetry` | `EarlyVelocityRetry.attempt` | Boar | | |
| 55 | `LocalPlayer::aiStep, the stop of a flight that landed` | `AuthInputPackets.stopFlightOnLanding` | `LocalPlayer::aiStep` | | |
| 56 | `Boar: Prediction.onPredictedInput` | `PredictionRunner.capturePrediction`, `Prediction.onPredictedInput` | Boar | | |
| 57 | `Boar: chunks after the move` | `insideUnloadedChunk`, `cleanChunksAtPlayerPosition` | Boar | | |
| 58 | `TickMovementEffectsSystem` | `BoarPlayer.postTick`, the glide, geyser and dolphin boosts, and the item in use | `TickMovementEffectsSystem` | `TickMovementEffectsSystem::registerSystems` 1051dcf50 | yes |
| 59 | `Boar: MovementJudge.judge` | `MovementJudge.judge`, the offset, the checks and the accept | Boar | | |
| 60 | `TickMobEffectsSystem` | `BoarPlayer.tickEffects` | `TickMobEffectsSystem` | `TickMobEffectsSystem::registerSystems` 1051dc17c | yes |

Steps 26 to 54 and step 56 run only on the prediction path, but steps 45 and 48 run on every path with the player's column loaded, but not from the start of a loading screen to the client's first movement tick after it, step 47 on every path with that column loaded, and step 31 takes the start and the stop of a riptide spin on the other paths too (`SpinAttackSystem.tickUnpredicted`). A step that ends the tick (the dismount teleport wait in step 23) skips the steps after it, but counts the effects itself. For a teleport that the client took on a held input, step 23 also runs steps 45, 47 and 48.

## Where Boar's order differs from the client's

Boar keeps its own order in these places:

- **The input systems run before the water sensing.** The client runs `LiquidBlocksFetch`, `InWaterSensingSystem` and `UnderWaterSensingSystem` in the normal tick before the AI step, and the AI step runs `registerMovementInputSystems`. Boar runs steps 4 to 17 before step 27, which senses the water.
- **One step for each input system.** The client first runs the part of each system that decides (sprint, swim, fly, glide, sneak) and later, in the same order, the part that acts. Boar reads the starts and stops from the packet, so it needs no first part.
- **The stop of a glide runs after its start.** The client registers `StopGlidingIntentSystem` before the systems that start and end the glide. Boar runs it after them, so that it also ends a glide that this input starts on the ground.
- **The effects tick last.** The client registers `TickMobEffectsSystem` just before `TickMovementEffectsSystem`. Boar counts the effect times after the judge, which needs the effects that the tick had, in step 60.
- **The chunk filter runs after the input.** The client registers `InitialTickFilterSystem::ValidChunkFilter` first. Boar runs it as step 19, after steps 4 to 17.
- **A geyser gives its effect after the move.** The client's block gives it before the movement tick. `GeyserBoost` gives it together with the push, from the box at the start of the tick.
