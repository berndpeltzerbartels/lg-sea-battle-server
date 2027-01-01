package de.kuestenkrieg.game;

import java.util.List;

/**
 * A ship went down: the one report the clients use for the kill feed and for the message aboard.
 * People are player ids; the clients show their names from the player list. {@code weapon}: torpedo,
 * bomb, depth-charge, cannon, flak, ram, wreck, or null when nothing caused it from outside.
 *
 * @param crew        the people aboard the lost ship, captain included
 * @param captainId   the lost ship's captain, if a person
 * @param causeShipId the ship that fired or rammed, or the sinking wreck's ship
 * @param causeCaptainId that ship's captain, if a person
 * @param shooterId   the person who fired or rammed (a gunner need not be the captain); null for a bot
 */
public record ShipLossSnapshot(
        String id,
        double t,
        String shipId,
        String teamId,
        String designation,
        String vehicleType,
        String captainId,
        List<String> crew,
        String weapon,
        String causeShipId,
        String causeTeamId,
        String causeDesignation,
        String causeVehicleType,
        String causeCaptainId,
        String shooterId,
        double x,
        double z
) {
}
