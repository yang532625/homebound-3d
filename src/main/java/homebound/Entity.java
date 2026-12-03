package homebound;

import java.awt.Graphics2D;

/** Base class for everything that moves in the world. */
public abstract class Entity {
    public double x, y, vx, vy, r;
    public boolean dead;

    public abstract void update(World w, double dt);

    public abstract void draw(Graphics2D g, World w);

    public boolean overlaps(Entity o) {
        return overlaps(o.x, o.y, o.r);
    }

    public boolean overlaps(double ox, double oy, double or) {
        double dx = ox - x, dy = oy - y, rr = or + r;
        return dx * dx + dy * dy < rr * rr;
    }

    public double dist(double ox, double oy) {
        return Math.hypot(ox - x, oy - y);
    }
}
