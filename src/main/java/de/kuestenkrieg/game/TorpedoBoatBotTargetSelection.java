package de.kuestenkrieg.game;

import static de.kuestenkrieg.game.GameRules.*;

import java.util.Map;
import java.util.Objects;

/** Standard torpedo-boat contacts, U-boat hunt and remembered attack courses. */
public final class TorpedoBoatBotTargetSelection implements VehicleBotTargetSelection<TorpedoBoat> {
  private final WaterBotTargetSelection waterTargets;

  public TorpedoBoatBotTargetSelection() {
    this(new WaterBotTargetSelection());
  }

  TorpedoBoatBotTargetSelection(WaterBotTargetSelection waterTargets) {
    this.waterTargets = Objects.requireNonNull(waterTargets);
  }

  @Override
  public Vehicle select(TorpedoBoat boat, BotTargetSituation situation, long tickId) {
    Vehicle chosen = waterTargets.select(boat, situation, tickId);
    return boat instanceof Destroyer destroyer ? DestroyerEscort.keptTarget(destroyer, situation, chosen) : chosen;
  }

  @Override
  public void observe(TorpedoBoat boat, BotTargetSituation situation, long tickId) {
    waterTargets.observe(situation, tickId);
  }

  @Override
  public void sonarContact(
      TorpedoBoat boat, BotTargetSituation situation, Submarine target, long tickId) {
    waterTargets.sonarContact(situation, target, tickId);
  }

  @Override
  public Map<String, BotSubmarineHunt.Detection> submarineDetections(double now) {
    return waterTargets.submarineDetections(now);
  }

  @Override
  public BotGoal goal(
      TorpedoBoat boat, BotTargetSituation situation, Vehicle contact, boolean advanceSearch) {
    updateOrders(boat, contact, situation.timeSeconds());
    return navigationGoal(situation, boat, contact, advanceSearch);
  }

  private void updateOrders(TorpedoBoat boat, Vehicle contact, double now) {
    if (boat.submarineSearch() != null && !boat.submarineSearch().active(now))
      boat.submarineSearch(null);
    if (boat.botSubmarineAttackCourse != null && now >= boat.botSubmarineAttackCourse.until()) {
      boat.botSubmarineAttackCourse = null;
      if (contact == null) boat.botNavigation.target = null;
    }
    if (contact != null) {
      double distance = boat.position().distanceTo(contact.position());
      if (contact instanceof Submarine
          && contact.isHumanControlled()
          && distance <= BotNavigation.RADAR_RING) {
        boat.botSubmarineAttackCourse =
            new SurfaceVehicle.SubmarineAttackCourse(
                contact.id(),
                contact.position(),
                contact.heading(),
                now + BOT_SUBMARINE_ATTACK_CONTINUATION_SECONDS);
      } else boat.botSubmarineAttackCourse = null;
    }
  }

  private BotGoal navigationGoal(
      BotTargetSituation situation, TorpedoBoat boat, Vehicle contact, boolean advanceSearch) {
    if (boat instanceof Destroyer destroyer) {
      Freighter escorted = DestroyerEscort.freighter(destroyer, situation.session());
      // A submarine hunt (sonar search or a sighted periscope) runs its course first: it is short.
      boolean hunting = destroyer.submarineSearch() != null || destroyer.botSubmarineAttackCourse != null;
      if (escorted != null && !hunting) {
        var config = situation.config().destroyerBot();
        double leash = config.escortRange();
        // Escort first: only an enemy near the freighter draws the destroyer off its screen. On the way
        // to a freighter still far off, it takes on whatever comes within reach of its guns.
        boolean underway = destroyer.position().distanceTo(escorted.position()) > leash + DestroyerEscort.SCREEN_AHEAD;
        double distance = contact == null ? Double.POSITIVE_INFINITY : destroyer.position().distanceTo(contact.position());
        // A fight once begun goes on a little further out, so it does not break off at the edge of range.
        double now = situation.timeSeconds();
        boolean engaged = contact != null && contact.id().equals(destroyer.engagedTargetId);
        double reach = config.cannonRange() + (engaged ? DestroyerEscort.ENGAGE_MARGIN : 0);
        // A fight once begun lasts at least ENGAGE_SECONDS while the enemy stays in reach: no turning back to
        // the freighter as soon as the enemy crosses the edge of gun range, and round again when it is back.
        if (contact != null && (engaged && now < destroyer.engagedUntil && distance <= reach
            || DestroyerEscort.threatens(escorted, contact, leash)
            || DestroyerEscort.carriesTorpedoes(contact) && distance <= reach
            || underway && distance <= reach)) {
          if (!engaged) destroyer.engagedTargetId = contact.id();
          destroyer.engagedUntil = Math.max(destroyer.engagedUntil, engaged ? destroyer.engagedUntil : now + DestroyerEscort.ENGAGE_SECONDS);
          // The guns reach far: within range it simply shoots and keeps to its escort. It steers for the
          // enemy only to bring it within range, and then stops closing in well inside it.
          double hold = config.cannonRange() * (destroyer.closingIn ? DestroyerEscort.CLOSE_IN_UNTIL : DestroyerEscort.CLOSE_IN_FROM);
          // It follows an enemy it cannot reach with its guns (too far, or out of sight behind a headland),
          // and stops following as soon as the guns reach it.
          destroyer.closingIn = distance > hold
              || !BotDestroyerGunnery.clearSight(destroyer, contact, situation.session().worldMap());
          if (destroyer.closingIn) {
            destroyer.escortWaypoint = null;
            return BotGoal.enemy(contact);
          }
        } else {
          destroyer.engagedTargetId = null;
          destroyer.closingIn = false;
        }
        return DestroyerEscort.goal(destroyer, escorted, situation.session().worldMap());
      }
    }
    var search = boat.submarineSearch();
    boolean localContact =
        contact != null
            && (boat.position().distanceTo(contact.position()) <= BotNavigation.ENCOUNTER_RANGE
                || contact.isSubmarine() && contact.isHumanControlled());
    if (contact != null && (search == null || localContact)) {
      return BotGoal.enemy(contact);
    }
    var attack = boat.botSubmarineAttackCourse;
    if (attack != null) {
      Vector2 forward = Vector2.fromHeading(attack.heading());
      Vector2 offset = boat.position().subtract(attack.position());
      double along = offset.x() * forward.x() + offset.z() * forward.z();
      Vector2 point = attack.position().add(forward.scale(Math.max(0, along) + 60));
      return new BotGoal(
          BotGoal.Kind.LAST_KNOWN_COURSE,
          attack.targetId(),
          boat.botNavigation.targetLife,
          point.x(),
          point.z());
    }
    if (search != null) {
      Vector2 point = advanceSearch ? search.destination(boat) : search.currentDestination();
      return new BotGoal(BotGoal.Kind.SEARCH, null, -1, point.x(), point.z());
    }
    return waterTargets.fallbackGoal(boat, situation);
  }
}
