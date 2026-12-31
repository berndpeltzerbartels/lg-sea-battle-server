package de.kuestenkrieg.game;

/**
 * Hull outline in torpedo-boat model units (scaled by TORPEDO_BOAT_SCALE), as the client
 * models draw it: forward is model z, right is model x. Submarines and planes keep using the
 * torpedo-boat profile where they did before.
 */
record HullProfile(
        double sternZ,
        double bowZ,
        double[][] topHalfWidths,
        double[][] deckY,
        double[] sampleForwards,
        double ramSideForwardMin,
        double ramSideForwardMax,
        CriticalBox[] flakCriticalBoxes,
        double broadPhaseHalfLength,
        double torpedoMuzzleForward,
        double torpedoMuzzleSide) {

    /** Superstructure where a flak hit sinks the ship (bridge, funnel). */
    record CriticalBox(double forwardMin, double forwardMax, double yMin, double yMax, double halfRight) {
        boolean contains(double forward, double localY, double absRight) {
            return localY >= yMin && localY <= yMax && forward >= forwardMin && forward <= forwardMax && absRight <= halfRight;
        }
    }

    static final HullProfile TORPEDO_BOAT = new HullProfile(
            -4.2,
            3.68,
            new double[][]{
                    {-4.2, 0.31}, {-3.45, 0.53}, {-2.25, 0.73}, {-1.1, 0.79}, {-0.22, 0.79}, {-0.04, 0.78},
                    {1.25, 0.67}, {2.42, 0.436}, {2.452, 0.4295}, {2.469, 0.4245}, {2.72, 0.35}, {3.18, 0.21},
                    {3.68, 0.01}},
            new double[][]{
                    {-4.2, 0.52}, {-3.45, 0.54}, {-2.25, 0.56}, {-1.1, 0.57}, {-0.22, 0.57}, {-0.04, 0.74},
                    {1.25, 0.74}, {2.42, 0.74}, {2.452, 0.74}, {2.469, 0.74}, {2.72, 0.736}, {3.18, 0.73},
                    {3.68, 0.73}},
            new double[]{-4.2 + 0.25, -3.0, -1.45, 0.2, 1.7, 3.68 - 0.25},
            -2.85,
            2.95,
            new CriticalBox[]{
                    new CriticalBox(0.32, 1.24, 0.72, 1.72, 0.62),
                    new CriticalBox(-1.5, 0.24, 0.78, 1.92, 0.26)},
            5.1,
            5.0,
            0.56);

    /** Matches the client's destroyerModel.js sections, houses and tubes. */
    static final HullProfile DESTROYER = new HullProfile(
            -6.6,
            7.8,
            // Same outline as destroyerHullSections() in the client's destroyerModel.js.
            new double[][]{
                    {-6.6, 0.65}, {-6.0, 0.875}, {-4.5, 1.0}, {-1.0, 1.05}, {2.06, 1.04}, {2.14, 1.035},
                    {3.0, 1.014}, {3.816, 0.993}, {4.584, 0.935}, {5.256, 0.851}, {5.832, 0.752}, {6.312, 0.645}, {6.744, 0.526}, {7.104, 0.404}, {7.392, 0.285}, {7.608, 0.171}, {7.742, 0.074}, {7.8, 0.005}},
            new double[][]{
                    {-6.6, 0.78}, {-6.0, 0.78}, {-4.5, 0.78}, {-1.0, 0.78}, {2.06, 0.8}, {2.14, 1.0},
                    {3.0, 1.012}, {4.584, 1.044}, {5.832, 1.089}, {6.744, 1.129}, {7.392, 1.161}, {7.742, 1.179}, {7.8, 1.182}},
            new double[]{-6.6 + 0.25, -5.0, -3.2, -1.4, 0.4, 2.2, 4.0, 5.5, 6.7, 7.8 - 0.35},
            -5.0,
            5.8,
            new CriticalBox[]{
                    new CriticalBox(2.5, 4.15, 1.0, 2.25, 0.78),
                    // Funnels: deck 0.8 + casing 0.38 + funnel 1.05 (client DESTROYER_FUNNEL), radius 0.3.
                    new CriticalBox(0.75, 1.75, 0.8, 2.23, 0.3),
                    new CriticalBox(-1.45, -0.45, 0.8, 2.23, 0.3)},
            5.1 + (7.8 - 4.2),
            // Tube mouth at 6.18, plus the torpedo boat's 2.74 from mouth to server launch point.
            6.18 + (5.0 - 2.26),
            0.62);

    /** Matches the client's freighterModel.js sections (topWidth / 2, top). No flak target areas. */
    static final HullProfile FREIGHTER = new HullProfile(
            -8.4,
            8.9,
            new double[][]{
                    {-8.4, 0.75}, {-7.9, 1.075}, {-7.0, 1.31}, {-5.5, 1.4}, {-2.0, 1.425}, {2.0, 1.425},
                    {5.0, 1.35}, {7.0, 1.05}, {8.2, 0.55}, {8.9, 0.005}},
            new double[][]{
                    {-8.4, 1.24}, {-7.9, 1.2}, {-7.0, 1.15}, {-5.5, 1.08}, {-2.0, 1.02}, {2.0, 1.02},
                    {5.0, 1.08}, {7.0, 1.22}, {8.2, 1.38}, {8.9, 1.48}},
            new double[]{-8.4 + 0.3, -6.3, -4.2, -2.1, 0, 2.1, 4.2, 6.3, 8.9 - 0.4},
            -6.6,
            7.2,
            new CriticalBox[0],
            5.1 + (8.9 - 4.2),
            0,
            0);

    static HullProfile of(Vehicle vehicle) {
        return vehicle instanceof Destroyer ? DESTROYER : vehicle instanceof Freighter ? FREIGHTER : TORPEDO_BOAT;
    }

    boolean forwardInside(double forward, double margin) {
        return forward >= sternZ - margin && forward <= bowZ + margin;
    }

    double halfWidthAt(double forward) {
        return interpolate(topHalfWidths, forward);
    }

    double deckYAt(double forward) {
        return interpolate(deckY, forward);
    }

    double length() {
        return bowZ - sternZ;
    }

    private static double interpolate(double[][] sections, double forward) {
        if (forward <= sections[0][0]) return sections[0][1];
        for (int i = 0; i < sections.length - 1; i += 1) {
            double from = sections[i][0];
            double to = sections[i + 1][0];
            if (forward <= to) {
                double t = (forward - from) / (to - from);
                return sections[i][1] + (sections[i + 1][1] - sections[i][1]) * t;
            }
        }
        return sections[sections.length - 1][1];
    }
}
