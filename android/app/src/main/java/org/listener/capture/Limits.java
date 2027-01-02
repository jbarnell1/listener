package org.listener.capture;

/** Session limits, kept free of Android types so they can be unit tested. */
final class Limits {
    static final int STOP_AT = 20, RESUME_AT = 25;

    /** With Keep listening on, a low battery holds the session and releases it once there is
     *  charge to spare. The gap between the two levels stops it flapping around 20%. */
    static boolean batteryHold(boolean held, int percent, boolean charging) {
        if (percent < 0) return held;
        if (percent <= STOP_AT) return true;
        return held && !charging && percent < RESUME_AT;
    }

    private Limits() {}
}
