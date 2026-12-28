package dev.meak.seabattle.game;

import java.util.List;

public record Landmass(
    String kind,
    String name,
    double x,
    double z,
    double rx,
    double rz,
    double navigationRx,
    double navigationRz,
    double shallowRx,
    double shallowRz,
    Double radius,
    double heightScale,
    Double peakBoost,
    Double coastRoughness,
    Caldera caldera,
    List<Fjord> fjords,
    List<Waterway> waterways,
    List<Lake> lakes) {}
