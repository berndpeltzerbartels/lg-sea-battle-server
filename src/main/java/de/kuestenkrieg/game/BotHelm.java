package de.kuestenkrieg.game;

/** Cheap feedback steering: planning supplies a heading, never a persistent rudder position. */
final class BotHelm {
    private BotHelm() {}

    /** More precise tracking only on an unobstructed attack course; safety still wins. */
    static int aimRudder(double heading, double turnVelocity, double speed, BotTorpedoAim aim) {
        return aimRudder(heading, turnVelocity, speed, aim, .40, .45, .0015);
    }

    static int aimRudder(double heading, double turnVelocity, double speed, BotTorpedoAim aim,
                         de.kuestenkrieg.webapp.gameconfig.BotCombatConfig config) {
        return aimRudder(heading, turnVelocity, speed, aim, config.aimResponse(),
                config.aimTurnDamping(), config.aimMinCorrectionAngle());
    }

    private static int aimRudder(double heading, double turnVelocity, double speed, BotTorpedoAim aim,
                                 double response, double damping, double minCorrectionAngle) {
        double error = MathSupport.normalizeAngle(aim.heading() - heading);
        double turnLimit = (speed >= 0 ? .24 : -.16)
                * MathSupport.clamp(Math.abs(speed) / 4.2, 0, 1);
        if (Math.abs(turnLimit) < .005) return rudder(heading, turnVelocity, speed, aim.heading());
        double command = aim.angularVelocity() / turnLimit
                + (error / response + (aim.angularVelocity() - turnVelocity) * damping)
                    * (speed >= 0 ? 1 : -1);
        int rudder = (int) Math.round(MathSupport.clamp(command, -1, 1) * 35);
        if (rudder == 0 && Math.abs(error) > minCorrectionAngle)
            rudder = (error * turnLimit > 0 ? 1 : -1);
        return rudder;
    }

    /**
     * Holds the rudder like a person at the wheel: whole 5 degree steps, each kept at least
     * RUDDER_HOLD seconds; a change of 15 degrees or more, or to the other side, is made at once.
     */
    static final class Helmsman {
        static final int RUDDER_STEP = 5, URGENT_CHANGE = 15;
        static final double RUDDER_HOLD = 1.5;
        private int held;
        private double heldUntil = Double.NEGATIVE_INFINITY;

        int hold(int rudder, double now) {
            int target = (int) Math.round(rudder / (double) RUDDER_STEP) * RUDDER_STEP;
            if (target != held && (now >= heldUntil || Math.abs(target - held) >= URGENT_CHANGE || target * held < 0)) {
                held = target;
                heldUntil = now + RUDDER_HOLD;
            }
            return held;
        }

        /** Another layer steers directly; the next held angle starts from its rudder. */
        void release(int rudder) {
            held = rudder;
            heldUntil = Double.NEGATIVE_INFINITY;
        }

        /** A person turns the wheel at most RUDDER_RATE degrees per second (client: rudder key held). */
        static final double RUDDER_RATE = 60;
    }

    /** The destroyer at its guns: at most 15 degrees of rudder, so it turns in wide, steady arcs. */
    static int gentleRudder(double heading, double turnVelocity, double speed, double desiredHeading) {
        double error = MathSupport.normalizeAngle(desiredHeading - heading);
        double correction = error - turnVelocity * .9;
        double direction = speed < -.05 ? -1 : 1;
        return (int) Math.round(MathSupport.clamp(correction / .6, -1, 1) * 15 * direction);
    }

    static int rudder(double heading, double turnVelocity, double speed, double desiredHeading) {
        double error = MathSupport.normalizeAngle(desiredHeading - heading);
        // Start straightening before reaching the course; the hull still has angular momentum.
        double correction = error - turnVelocity * .55;
        double direction = speed < -.05 ? -1 : 1;
        return (int) Math.round(MathSupport.clamp(correction / .58, -1, 1) * 35 * direction);
    }
}
