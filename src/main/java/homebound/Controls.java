package homebound;

/** What the ship needs from a pilot: a human (Input) or the test bot (Bot). */
public interface Controls {
    double moveX();

    double moveY();

    double aimX();

    double aimY();

    boolean fire();

    /** True only on the frame the dash was requested. */
    boolean dash();
}
