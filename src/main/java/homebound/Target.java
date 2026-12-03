package homebound;

/** Anything the player can shoot: asteroids and enemy ships. */
public abstract class Target extends Entity {
    public double hp, maxHp, flash;
    public int contactDamage, score;

    /** Applies damage. Returns true if this hit destroyed the target. */
    public boolean hit(World w, double dmg, double hx, double hy) {
        if (dead || invulnerable()) return false;
        hp -= dmg;
        flash = 0.09;
        onHit(w, hx, hy);
        if (hp <= 0) {
            dead = true;
            destroyed(w);
            return true;
        }
        return false;
    }

    public boolean invulnerable() { return false; }

    protected void onHit(World w, double hx, double hy) { }

    protected abstract void destroyed(World w);
}
