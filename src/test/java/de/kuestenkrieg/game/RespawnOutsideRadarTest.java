package de.kuestenkrieg.game;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * Bots come back outside a player's radar. Freighters are run by the scenario, not by a player, so they
 * must not count as players: they used to crowd out the far spawn points and push bots into the radar.
 */
class RespawnOutsideRadarTest {
  @Test
  void noBotComesBackInsideThePlayersRadarInTwentyMinutes() {
    for (String setup : List.of("default", "dense-land")) {
      GameSession session = new GameSession(new DefaultGameSetupFactory(new WorldMapService()).setup(setup, List.of()));
      var radar = new RadarService();
      var navigation = new NavigationService();
      session.update(.1, radar, navigation, session.worldMap());
      String[] humanId = {null};
      humanId[0] = session.reenter("player-test", "light", "torpedo-boat").orElseThrow().id();
      Map<String, String> states = new HashMap<>();
      int activeSince = 0, respawns = 0;
      double nearest = Double.POSITIVE_INFINITY;
      for (int tick = 0; tick < 12000; tick++) {
        session.update(.1, radar, navigation, session.worldMap());
        List<Vehicle> ships = session.calculationShips();
        Vehicle human = ships.stream().filter(v -> v.id().equals(humanId[0])).findFirst().orElseThrow();
        // A sunk player's ship goes back to the bots; the player then comes back in, as the client does.
        if (!human.isHumanControlled()) {
          activeSince = Integer.MAX_VALUE;
          if (tick % 50 == 0) session.reenter("player-test", "light", "torpedo-boat").ifPresent(ship -> humanId[0] = ship.id());
          continue;
        }
        if (!"active".equals(human.state())) activeSince = Integer.MAX_VALUE;
        else if (activeSince == Integer.MAX_VALUE) activeSince = tick;
        // The player sits still and keeps reporting, as a client does, so the ship stays a player's.
        if (tick % 5 == 0)
          session.updatePlayerState(new PlayerStateUpdate("player-test", "light", human.position().x(), human.position().z(),
              human.heading(), 0, 0, GameRules.ENGINE_STOP, 0, 0, true, "torpedo-boat", 0, 0, null, null, null, null),
              navigation, session.worldMap());
        for (Vehicle v : ships) {
          String before = states.put(v.id(), v.state());
          if (v == human || v instanceof Freighter || !"sunk".equals(before) || !"active".equals(v.state())) continue;
          // Right after the player's own return the far points were chosen against the old position.
          if (tick - activeSince < 100) continue;
          respawns++;
          nearest = Math.min(nearest, v.position().distanceTo(human.position()));
        }
      }
      System.out.printf(Locale.ROOT, "Bot respawns on %s with one player, 20 minutes: %d, nearest to the player %.0f%n",
          setup, respawns, nearest);
      assertTrue(respawns > 50, setup);
      assertTrue(nearest > RadarService.RADAR_RANGE, setup + ": a bot came back " + Math.round(nearest) + " from the player");
    }
  }
}
