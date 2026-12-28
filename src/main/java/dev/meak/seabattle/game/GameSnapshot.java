package dev.meak.seabattle.game;

import java.util.List;
import java.util.Map;

public record GameSnapshot(
        String type,
        String sessionId,
        String state,
        double t,
        List<VehicleSnapshot> ships,
        List<TorpedoSnapshot> torpedoes,
        List<TorpedoImpactSnapshot> torpedoImpacts,
        List<BombSnapshot> bombs,
        List<BombImpactSnapshot> bombImpacts,
        List<FlakProjectileSnapshot> flakProjectiles,
        List<FlakProjectileSnapshot> weaponShots,
        List<ProjectileHitSnapshot> flakHits,
        List<FlakImpactSnapshot> flakImpacts,
        List<RamHitSnapshot> ramHits,
        Map<String, Integer> destroyedShipsByTeam,
        Map<String, Integer> killsByPlayer,
        String instanceId,
        List<DepthChargeSnapshot> depthCharges,
        Map<String, DepthChargeControlSnapshot> depthChargeControls,
        Map<String, PeriscopeWarnings.Warning> periscopeWarnings,
        Map<String, AircraftAttackWarnings.Warning> aircraftWarnings,
        Map<String, BotSubmarineHunt.Detection> submarineDetections,
        List<ShipWreckSnapshot> wrecks,
        GameMode mode,
        String winningTeam
) {
}
