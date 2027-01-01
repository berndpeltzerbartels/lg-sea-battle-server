package de.kuestenkrieg.game;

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
        /** The colour's losses weighted by ship value (torpedo boat 1, freighter 2, destroyer and submarine 3). */
        Map<String, Integer> lossPointsByTeam,
        Map<String, Integer> killsByPlayer,
        String instanceId,
        List<DepthChargeSnapshot> depthCharges,
        Map<String, DepthChargeControlSnapshot> depthChargeControls,
        Map<String, PeriscopeWarnings.Warning> periscopeWarnings,
        Map<String, AircraftAttackWarnings.Warning> aircraftWarnings,
        Map<String, BotSubmarineHunt.Detection> submarineDetections,
        List<ShipWreckSnapshot> wrecks,
        GameMode mode,
        String winningTeam,
        /** Ships that went down in the last seconds, with cause and people. */
        List<ShipLossSnapshot> shipLosses
) {
    /**
     * The state as browsers receive it: without the positions of every projectile in flight.
     * Each shot reaches the browsers once in {@code weaponShots} (origin, velocity, firing time);
     * they fly it on the same ballistic curve and end it on its impact or hit. Sending every
     * flight position ten times a second grew with each shell's whole flight time.
     */
    public GameSnapshot withoutFlightTracks() {
        return new GameSnapshot(type, sessionId, state, t, ships, torpedoes, torpedoImpacts, bombs, bombImpacts,
                List.of(), weaponShots, flakHits, flakImpacts, ramHits, destroyedShipsByTeam, lossPointsByTeam, killsByPlayer,
                instanceId, depthCharges, depthChargeControls, periscopeWarnings, aircraftWarnings,
                submarineDetections, wrecks, mode, winningTeam, shipLosses);
    }
}
