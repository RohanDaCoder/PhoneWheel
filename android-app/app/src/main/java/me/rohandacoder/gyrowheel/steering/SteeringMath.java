package me.rohandacoder.gyrowheel.steering;

/** Quaternion helpers for steering angle extraction. Quaternions are [w,x,y,z]. */
public final class SteeringMath {
    private SteeringMath() {}

    public static float[] quatFromRotationVector(float[] v) {
        float w2 = 1f - (v[0]*v[0] + v[1]*v[1] + v[2]*v[2]);
        return new float[]{w2 > 0 ? (float) Math.sqrt(w2) : 0f, v[0], v[1], v[2]};
    }

    public static float[] qMul(float[] a, float[] b) {
        return new float[]{
            a[0]*b[0]-a[1]*b[1]-a[2]*b[2]-a[3]*b[3],
            a[0]*b[1]+a[1]*b[0]+a[2]*b[3]-a[3]*b[2],
            a[0]*b[2]-a[1]*b[3]+a[2]*b[0]+a[3]*b[1],
            a[0]*b[3]+a[1]*b[2]-a[2]*b[1]+a[3]*b[0]};
    }

    public static float[] qConj(float[] q) { return new float[]{q[0], -q[1], -q[2], -q[3]}; }

    /** Rotation about device Z (screen normal) in degrees — WHEEL mode steering. */
    public static float yawZ(float[] q) {
        return (float) Math.toDegrees(Math.atan2(2*(q[0]*q[3]+q[1]*q[2]), 1-2*(q[2]*q[2]+q[3]*q[3])));
    }

    /** Rotation about device X in degrees — TILT mode steering. */
    public static float rollX(float[] q) {
        return (float) Math.toDegrees(Math.atan2(2*(q[0]*q[1]+q[2]*q[3]), 1-2*(q[1]*q[1]+q[2]*q[2])));
    }

    public static float wrap180(float a) { while (a > 180) a -= 360; while (a < -180) a += 360; return a; }
}
