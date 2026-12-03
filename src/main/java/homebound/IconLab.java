package homebound;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.geom.AffineTransform;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.util.Random;

/**
 * Developer tool: renders the HOMEBOUND app icon from the game's own art: the HALCYON (baked with the R3 renderer),
 * its methane plume (Fx) and the procedural Earth (Planet), lit by the game's Sun from the upper left.
 * The ship heads down-right toward Earth: homebound.
 *
 * <p>Usage: {@code java -cp Homebound3D.jar homebound.IconLab OUTDIR}. Writes icon_N.png (N = 16..1024),
 * mac_N.png (Apple grid: artwork inset to 824/1024) and HOMEBOUND.ico; build the .icns on a Mac with iconutil.
 */
final class IconLab {
    private IconLab() { }

    static final int S = 1024;

    public static void main(String[] a) throws Exception {
        System.setProperty("java.awt.headless", "true");
        File dir = new File(a.length > 0 ? a[0] : "icon");
        dir.mkdirs();
        BufferedImage art = artwork(S);                       // full-bleed square artwork
        BufferedImage win = tile(art, 0.02);                  // Windows / window icon: nearly full canvas
        BufferedImage mac = tile(art, 100.0 / 1024);          // macOS: Apple's 824 px body on a 1024 canvas
        ImageIO.write(art, "png", new File(dir, "art_1024.png"));
        int[] sizes = {16, 24, 32, 48, 64, 128, 256, 512, 1024};
        for (int n : sizes) {
            ImageIO.write(scale(win, n), "png", new File(dir, "icon_" + n + ".png"));
            ImageIO.write(scale(mac, n), "png", new File(dir, "mac_" + n + ".png"));
        }
        writeIco(new File(dir, "HOMEBOUND.ico"), win, new int[]{16, 24, 32, 48, 64, 128, 256});
        System.out.println("icon written to " + dir.getAbsolutePath());
    }

    // ------------------------------------------------------------------------------------------ artwork
    static BufferedImage artwork(int n) {
        BufferedImage img = new BufferedImage(n, n, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        hq(g);
        double k = n / 1024.0;

        // deep space: faint blue toward the Sun (upper left), black toward the far corner
        g.setPaint(new RadialGradientPaint(new Point.Double(220 * k, 180 * k), (float) (1150 * k),
                new float[]{0f, 0.45f, 1f}, new Color[]{new Color(0x16244A), new Color(0x070B1C), new Color(0x020309)}));
        g.fillRect(0, 0, n, n);
        // a whisper of nebula along the diagonal
        g.setPaint(new RadialGradientPaint(new Point.Double(300 * k, 640 * k), (float) (420 * k),
                new float[]{0f, 1f}, new Color[]{new Color(70, 60, 140, 46), new Color(70, 60, 140, 0)}));
        g.fillRect(0, 0, n, n);
        stars(g, n);

        // Earth, low right, lit from the upper left: the bright crescent faces the incoming ship
        int R = (int) Math.round(560 * k);
        Planet earth = Planet.create("earth", R);
        earth.setRotation(Math.toRadians(-60));
        earth.setLight(-0.05, -0.80, -0.60);                // Sun just behind Earth: sunrise crescent, city lights below
        earth.drawNow(g, 900 * k, 1010 * k);
        sunrise(g, 872 * k, 452 * k, k);                    // the Sun peeking over the limb (as in the game's finale)

        // HALCYON, nose toward Earth, engines lit
        double ang = Math.toRadians(36);                    // clockwise on screen: heading down-right
        double zoom = 6.4 * k;
        R3.Model md = Models.ship();
        double ppu0 = md.ppu;
        md.ppu = ppu0 * zoom;
        md.size = (int) Math.ceil(md.size * zoom) | 1;
        md.outline = 0;
        R3.Out o = R3.render(md, R3.rotZ(ang));
        double cx = 405 * k, cy = 372 * k;                  // ship centre on the canvas

        // plumes behind the three bells (nozzle exits from Models.ENGINES, in game pixels at SHIP_PPU)
        AffineTransform keep = g.getTransform();
        g.translate(cx, cy);
        g.rotate(ang);
        double pz = zoom;                                     // game px -> icon px
        g.setComposite(AlphaComposite.SrcOver);
        BufferedImage pl = Fx.plume(Fx.PLUME_LEVELS - 1);
        for (double[] e : Models.ENGINES) {
            double ex = e[0] * pz, ey = e[1] * pz;
            double w = pl.getWidth() * pz * 1.15, h = pl.getHeight() * pz * 0.9;
            g.drawImage(pl, (int) Math.round(ex - w), (int) Math.round(ey - h / 2), (int) Math.round(w), (int) Math.round(h), null);
        }
        // soft exhaust glow
        double gx = Models.ENGINES[1][0] * pz - 30 * k;
        g.setPaint(new RadialGradientPaint(new Point.Double(gx, 0), (float) (150 * k),
                new float[]{0f, 0.35f, 1f}, new Color[]{new Color(190, 225, 255, 170), new Color(80, 130, 255, 60), new Color(40, 80, 255, 0)}));
        g.fill(new Rectangle.Double(gx - 160 * k, -160 * k, 320 * k, 320 * k));
        g.setTransform(keep);

        g.drawImage(o.base, (int) Math.round(cx - md.size / 2.0), (int) Math.round(cy - md.size / 2.0), null);
        if (o.emis != null) g.drawImage(o.emis, (int) Math.round(cx - md.size / 2.0), (int) Math.round(cy - md.size / 2.0), null);
        md.ppu = ppu0;

        // gentle vignette keeps the edges dark so the tile reads on light and dark docks alike
        g.setPaint(new RadialGradientPaint(new Point.Double(n / 2.0, n / 2.0), (float) (n * 0.75),
                new float[]{0.6f, 1f}, new Color[]{new Color(0, 0, 0, 0), new Color(0, 0, 0, 120)}));
        g.fillRect(0, 0, n, n);
        g.dispose();
        return img;
    }

    /** Sunrise flare: warm core, wide soft glow and a thin anamorphic streak along the horizon. */
    private static void sunrise(Graphics2D g, double x, double y, double k) {
        g.setPaint(new RadialGradientPaint(new Point.Double(x, y), (float) (230 * k), new float[]{0f, 0.25f, 1f},
                new Color[]{new Color(255, 214, 160, 120), new Color(255, 170, 90, 40), new Color(255, 140, 60, 0)}));
        g.fill(new java.awt.geom.Ellipse2D.Double(x - 230 * k, y - 230 * k, 460 * k, 460 * k));
        AffineTransform keep = g.getTransform();
        g.translate(x, y);
        g.rotate(Math.toRadians(-3));                         // streak follows the limb's tangent
        g.scale(1, 0.035);
        g.setPaint(new RadialGradientPaint(new Point.Double(0, 0), (float) (340 * k), new float[]{0f, 0.3f, 1f},
                new Color[]{new Color(255, 236, 210, 210), new Color(255, 190, 120, 70), new Color(255, 160, 80, 0)}));
        g.fill(new java.awt.geom.Ellipse2D.Double(-340 * k, -340 * k, 680 * k, 680 * k));
        g.setTransform(keep);
        g.setPaint(new RadialGradientPaint(new Point.Double(x, y), (float) (34 * k), new float[]{0f, 0.4f, 1f},
                new Color[]{new Color(255, 255, 250, 255), new Color(255, 236, 200, 200), new Color(255, 200, 140, 0)}));
        g.fill(new java.awt.geom.Ellipse2D.Double(x - 34 * k, y - 34 * k, 68 * k, 68 * k));
    }

    private static void stars(Graphics2D g, int n) {
        Random r = new Random(1060);
        double k = n / 1024.0;
        for (int i = 0; i < 150; i++) {
            double x = r.nextDouble() * n, y = r.nextDouble() * n;
            if (Math.hypot(x - 900 * k, y - 1010 * k) < 600 * k) continue; // not in front of Earth
            double b = Math.pow(r.nextDouble(), 3);
            double rad = (0.8 + 2.2 * b) * k;
            int al = (int) (70 + 185 * b);
            int tint = r.nextInt(3);
            Color c = tint == 0 ? new Color(255, 236, 214, al) : tint == 1 ? new Color(214, 228, 255, al) : new Color(255, 255, 255, al);
            g.setColor(c);
            g.fill(new java.awt.geom.Ellipse2D.Double(x - rad, y - rad, rad * 2, rad * 2));
        }
    }

    /** The artwork clipped to a rounded tile (continuous-corner look), inset by margin (fraction of the canvas). */
    static BufferedImage tile(BufferedImage art, double margin) {
        int n = art.getWidth();
        BufferedImage out = new BufferedImage(n, n, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        hq(g);
        double m = n * margin, w = n - 2 * m, rr = w * 0.45;
        RoundRectangle2D.Double shape = new RoundRectangle2D.Double(m, m, w, w, rr, rr);
        // soft drop shadow (Apple grid leaves room for it)
        if (margin > 0.05) {
            for (int i = 12; i >= 1; i--) {
                g.setColor(new Color(0, 0, 0, 6));
                g.fill(new RoundRectangle2D.Double(m - i * 0.6, m + i * 1.4, w + i * 1.2, w + i * 0.6, rr, rr));
            }
        }
        g.setClip(shape);
        g.drawImage(art, (int) m, (int) m, (int) w, (int) w, null);
        g.setClip(null);
        // fine bevel: light from the upper left, matching the game's Sun
        g.setStroke(new BasicStroke((float) (n * 0.006)));
        g.setPaint(new GradientPaint((float) m, (float) m, new Color(170, 200, 255, 110), (float) (m + w), (float) (m + w), new Color(40, 60, 120, 30)));
        g.draw(new RoundRectangle2D.Double(m + n * 0.003, m + n * 0.003, w - n * 0.006, w - n * 0.006, rr, rr));
        g.dispose();
        return out;
    }

    /** High-quality downscale by repeated halving, then one bicubic step. */
    static BufferedImage scale(BufferedImage src, int n) {
        BufferedImage cur = src;
        while (cur.getWidth() / 2 >= n) cur = resize(cur, cur.getWidth() / 2);
        return cur.getWidth() == n ? cur : resize(cur, n);
    }

    private static BufferedImage resize(BufferedImage src, int n) {
        BufferedImage out = new BufferedImage(n, n, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        hq(g);
        g.drawImage(src, 0, 0, n, n, null);
        g.dispose();
        return out;
    }

    private static void hq(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
    }

    /** Windows .ico with PNG-compressed entries (Vista and later). */
    static void writeIco(File f, BufferedImage src, int[] sizes) throws Exception {
        byte[][] data = new byte[sizes.length][];
        for (int i = 0; i < sizes.length; i++) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            ImageIO.write(scale(src, sizes[i]), "png", bo);
            data[i] = bo.toByteArray();
        }
        try (DataOutputStream o = new DataOutputStream(new FileOutputStream(f))) {
            o.write(le16(0)); o.write(le16(1)); o.write(le16(sizes.length));
            int off = 6 + 16 * sizes.length;
            for (int i = 0; i < sizes.length; i++) {
                int s = sizes[i];
                o.write(s >= 256 ? 0 : s); o.write(s >= 256 ? 0 : s); o.write(0); o.write(0);
                o.write(le16(1)); o.write(le16(32));
                o.write(le32(data[i].length)); o.write(le32(off));
                off += data[i].length;
            }
            for (byte[] d : data) o.write(d);
        }
    }

    private static byte[] le16(int v) { return new byte[]{(byte) v, (byte) (v >> 8)}; }
    private static byte[] le32(int v) { return new byte[]{(byte) v, (byte) (v >> 8), (byte) (v >> 16), (byte) (v >> 24)}; }
}
