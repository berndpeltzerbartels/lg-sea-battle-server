package de.kuestenkrieg.game;

/** Deterministic hull motion, shared as parameters with the renderer. No rigid-body engine. */
final class WreckPhysics {
    static final double DURATION = 19;
    static final double SINK_DEPTH = 32 + 2.35 * SeaBattleGameConfig.TORPEDO_BOAT_SCALE;
    private static final double SCALE = SeaBattleGameConfig.TORPEDO_BOAT_SCALE;

    record Pose(double x, double y, double z, double pitch, double yaw, double roll) {}
    static Pose pose(Wreck wreck, double age) {
        Vehicle s = wreck.ship();
        age = Math.max(0, age);
        double t = MathSupport.clamp(age / wreck.sinkSeconds(), 0, 1);
        double ease = t < .5 ? 4*t*t*t : 1 - Math.pow(-2*t+2, 3)/2;
        boolean submerged = "submarine".equals(s.vehicleType()) && s.y() < -.88;
        // A shot-up freighter starts from its list and trim instead of upright; it ends on its side like any hull.
        double startRoll = s instanceof Freighter f ? Math.toRadians(Math.abs(f.heelDegrees())) : .12;
        double startPitch = s instanceof Freighter f ? Math.toRadians(f.trimDegrees()) : 0;
        return new Pose(s.position().x(), (s instanceof TorpedoBoat ? -.2*SCALE : s.y())-ease*wreck.sinkDepth(),
                s.position().z(), submerged ? 0 : startPitch-.28*ease, s.heading(),
                submerged ? 0 : wreck.sinkSide()*(startRoll+(1.57-startRoll)*ease));
    }

    static boolean hits(Wreck wreck, double age, Vehicle target) {
        return hits(wreck, age, new HullPose(target));
    }
    static boolean hits(Wreck wreck, double age, HullPose target) {
        if (age < 0 || age >= wreck.sinkSeconds() || "scout-plane".equals(wreck.ship().vehicleType())
                || target.vehicle() instanceof ScoutPlane) return false;
        Pose p = pose(wreck, age);
        if (Math.hypot(p.x-target.x(),p.z-target.z()) > 38 || Math.abs(p.y-target.y()) > 19) return false;
        double sy=Math.sin(p.yaw),cy=Math.cos(p.yaw),sp=Math.sin(p.pitch),cp=Math.cos(p.pitch),sr=Math.sin(p.roll),cr=Math.cos(p.roll);
        // Columns of Babylon's RotationYawPitchRoll matrix: right, up, forward.
        double[][] axes={{cy*cr+sy*sp*sr,cp*sr,-sy*cr+cy*sp*sr},
                {-cy*sr+sy*sp*cr,cp*cr,sy*sr+cy*sp*cr},{sy*cp,-sp,cy*cp}};
        boolean sub=target.vehicle() instanceof Submarine, wreckSub="submarine".equals(wreck.ship().vehicleType());
        HullProfile targetHull=HullProfile.of(target.vehicle()), wreckHull=HullProfile.of(wreck.ship());
        double min=sub?-5.02:targetHull.sternZ(),max=sub?5.02:targetHull.bowZ();
        double targetY=(sub?target.y():-.2*SCALE)+(sub?.105:.345)*SCALE,halfHeight=(sub?.405:.395)*SCALE;
        double sin=Math.sin(target.heading()),cos=Math.cos(target.heading());
        int steps=(int)Math.ceil((max-min)*SCALE/.6);
        // Sample the actual long hull, not just its centre; inflate by its cross-section.
        for(int i=0;i<=steps;i++) {
            double z=min+(max-min)*i/steps;
            double width=(sub?submarineWidth(z):targetHull.halfWidthAt(z))*SCALE;
            double dx=target.x()+sin*z*SCALE-p.x,dy=targetY-p.y,dz=target.z()+cos*z*SCALE-p.z;
            double[] local=new double[3],margin=new double[3];
            for(int a=0;a<3;a++) {
                local[a]=(dx*axes[a][0]+dy*axes[a][1]+dz*axes[a][2])/SCALE;
                margin[a]=(Math.abs(axes[a][0]*cos-axes[a][2]*sin)*width+Math.abs(axes[a][1])*halfHeight)/SCALE+.025;
            }
            double lo=wreckSub?-5.02:wreckHull.sternZ(),hi=wreckSub?5.02:wreckHull.bowZ();
            if(local[2]<lo-margin[2]||local[2]>hi+margin[2])continue;
            double f=MathSupport.clamp(local[2],lo,hi);
            double w=wreckSub?submarineWidth(f):wreckHull.halfWidthAt(f);
            if(Math.abs(local[0])<=w+margin[0] && local[1]>=(wreckSub?-.3:-.05)-margin[1]
                    && local[1]<=(wreckSub?.51:wreckHull.deckYAt(f))+margin[1])return true;
        }
        return false;
    }
    private static double submarineWidth(double z) {
        return .62*Math.sqrt(Math.max(.001,1-Math.pow(z/5.04,2)));
    }
}
