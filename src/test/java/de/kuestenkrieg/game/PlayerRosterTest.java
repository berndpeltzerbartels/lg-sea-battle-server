package de.kuestenkrieg.game;

import static org.junit.jupiter.api.Assertions.*;

import de.kuestenkrieg.webapp.account.Account;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.List;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

class PlayerRosterTest {
  @Test
  void aSunkCrewStaysInTheListWithItsShipAndPosts() throws Exception {
    var game = new GameStateService(new DefaultGameSetupFactory(new WorldMapService()), new RadarService(), new NavigationService(), TestGameConfigService.defaults());
    var players = new SeaBattlePlayerRegistry();
    var crew = new CrewService(game, players);
    String captain = crew.startOwnShip(new Account("CAP", "Captain", "CAP", "light", null), "torpedo-boat");
    var gun = crew.join(captain, new Account("GUN", "Gunner", "GUN", "light", null));
    String gunner = gun.members().stream().filter(m -> !m.playerId().equals(captain)).findFirst().orElseThrow().playerId();

    List<CrewService.RosterEntry> atSea = crew.roster(game.snapshot());
    assertEquals(2, atSea.size());
    var cap = entry(atSea, captain);
    var gunnerEntry = entry(atSea, gunner);
    assertEquals("active", cap.state());
    assertEquals("bridge", cap.station());
    assertEquals("Captain", cap.name());
    assertEquals("CAP", cap.alias());
    assertNotEquals("bridge", gunnerEntry.station());
    assertEquals(cap.shipId(), gunnerEntry.shipId(), "Both serve on one ship");
    assertTrue(cap.designation().matches("S \\d+"), "The ship's name, not the captain's alias: " + cap.designation());

    // The ship goes down: the server hands it back to the bots, the people stay.
    String shipId = cap.shipId();
    GameSnapshot sunk = withShips(game.snapshot(), ships -> ships.stream().map(s -> !s.id().equals(shipId) ? s
        : new VehicleSnapshot(s.id(), s.teamId(), s.x(), s.z(), s.heading(), 0, 0, 0, 2, "sunk", "bot", 0, s.vehicleType(), s.y(),
            0, 0, 0, 0, s.depthState(), s.lifeId(), null, null, s.designation())).toList());
    List<CrewService.RosterEntry> afterLoss = crew.roster(sunk);
    assertEquals(2, afterLoss.size(), "Nobody leaves the list for being sunk");
    assertEquals("sunk", entry(afterLoss, captain).state());
    assertEquals("sunk", entry(afterLoss, gunner).state());
    assertEquals(cap.designation(), entry(afterLoss, captain).designation(), "The lost ship keeps its name");
  }

  private static CrewService.RosterEntry entry(List<CrewService.RosterEntry> roster, String playerId) {
    return roster.stream().filter(e -> e.playerId().equals(playerId)).findFirst().orElseThrow();
  }

  @SuppressWarnings("unchecked")
  private static GameSnapshot withShips(GameSnapshot snapshot, UnaryOperator<List<VehicleSnapshot>> change) throws Exception {
    RecordComponent[] parts = GameSnapshot.class.getRecordComponents();
    Object[] values = new Object[parts.length];
    for (int i = 0; i < parts.length; i++) {
      values[i] = parts[i].getAccessor().invoke(snapshot);
      if (parts[i].getName().equals("ships")) values[i] = change.apply((List<VehicleSnapshot>) values[i]);
    }
    return GameSnapshot.class.getDeclaredConstructor(Arrays.stream(parts).map(RecordComponent::getType).toArray(Class[]::new))
        .newInstance(values);
  }
}
