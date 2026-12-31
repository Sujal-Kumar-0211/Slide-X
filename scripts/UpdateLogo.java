import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayDeque;
import javax.imageio.ImageIO;

/**
 * Preserves the exact 1:1 un-cropped proportions and curvy edges of the original
 * slide-x-logo.png everywhere (Home, Splash, HUD, Download Page, Play Store, Box Launchers)
 * while seamlessly adapting the left bleed for Circle Launchers / Settings circular masks.
 */
public class UpdateLogo {
    public static void main(String[] args) throws Exception {
        BufferedImage src = ImageIO.read(new File("attachments/f190bfc0-c4b9-40ea-8a22-a3ef7ceaac7d/slide-x-logo.png"));
        int s = 1024;
        BufferedImage scaled = new BufferedImage(s, s, BufferedImage.TYPE_INT_ARGB);
        Graphics2D gs = scaled.createGraphics();
        gs.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        gs.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        gs.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        gs.drawImage(src, 0, 0, s, s, null);
        gs.dispose();

        // Detect ONLY the outer black corner regions outside the original curvy squircle silhouette
        boolean[][] outerBlack = new boolean[s][s];
        ArrayDeque<int[]> q = new ArrayDeque<>();
        int[][] corners = {{0, 0}, {s - 1, 0}, {0, s - 1}, {s - 1, s - 1}};
        for (int[] c : corners) {
            if (isDarkCorner(scaled.getRGB(c[0], c[1]))) {
                outerBlack[c[1]][c[0]] = true;
                q.add(c);
            }
        }
        int[] dx = {1, -1, 0, 0}, dy = {0, 0, 1, -1};
        while (!q.isEmpty()) {
            int[] p = q.poll();
            for (int i = 0; i < 4; i++) {
                int nx = p[0] + dx[i], ny = p[1] + dy[i];
                if (nx >= 0 && nx < s && ny >= 0 && ny < s && !outerBlack[ny][nx] && isDarkCorner(scaled.getRGB(nx, ny))) {
                    outerBlack[ny][nx] = true;
                    q.add(new int[]{nx, ny});
                }
            }
        }

        // Exact 1:1 square (corners pure #FFFFFF) AND exact 1:1 original curvy squircle (corners transparent, anti-aliased)
        BufferedImage cleanSquare1024 = new BufferedImage(s, s, BufferedImage.TYPE_INT_ARGB);
        BufferedImage exactSquircle1024 = new BufferedImage(s, s, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < s; y++) {
            for (int x = 0; x < s; x++) {
                int rgb = scaled.getRGB(x, y);
                int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
                int sat = Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b));
                int mean = (r + g + b) / 3;
                boolean onOuterRim = y <= 2 || y >= s - 3 || x <= 2 || x >= s - 3;
                if (outerBlack[y][x]) {
                    cleanSquare1024.setRGB(x, y, 0xFFFFFFFF);
                    exactSquircle1024.setRGB(x, y, 0x00000000);
                } else if (isNearOuter(outerBlack, x, y, s, 4) && sat < 26) {
                    // Anti-aliased boundary between outer black corners and pure white squircle edge
                    int alpha = Math.max(0, Math.min(255, mean));
                    cleanSquare1024.setRGB(x, y, 0xFFFFFFFF);
                    exactSquircle1024.setRGB(x, y, (alpha << 24) | 0x00FFFFFF);
                } else if (onOuterRim && sat < 26) {
                    // Strip the 1-2px neutral dark rim from top/bottom/side flat edges without touching colored swoosh pixels
                    cleanSquare1024.setRGB(x, y, 0xFFFFFFFF);
                    exactSquircle1024.setRGB(x, y, 0xFFFFFFFF);
                } else {
                    int opaque = 0xFF000000 | (rgb & 0xFFFFFF);
                    cleanSquare1024.setRGB(x, y, opaque);
                    exactSquircle1024.setRGB(x, y, opaque);
                }
            }
        }

        // 1. Exact 1:1 original curvy-box logo (512x512) for in-app Home, Splash, Working HUD, Download Page
        BufferedImage squircle512 = scaleSquare(exactSquircle1024, 512);
        new File("app/src/main/res/drawable-nodpi").mkdirs();
        ImageIO.write(squircle512, "PNG", new File("app/src/main/res/drawable-nodpi/ic_logo_squircle.png"));
        ImageIO.write(squircle512, "PNG", new File("download-page/logo.png"));

        // 2. Play Store 512x512 (exact 1:1 un-cropped white square)
        BufferedImage playStore512 = scaleSquare(cleanSquare1024, 512);
        ImageIO.write(playStore512, "PNG", new File("assets_out/play_store_512.png"));

        // 3. Adaptive foreground (432x432 = 108dp @ xxxhdpi):
        // Places exact 1:1 un-cropped logo into the 72dp viewport (72..360) and smoothly extends
        // only the left bleed margin (0..72) so Circle & Curvy-Box masks never chop a straight line.
        int fgSize = 432;
        BufferedImage fgOpaque = new BufferedImage(fgSize, fgSize, BufferedImage.TYPE_INT_ARGB);
        Graphics2D gf = fgOpaque.createGraphics();
        gf.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        gf.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        gf.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        gf.setColor(Color.WHITE);
        gf.fillRect(0, 0, fgSize, fgSize);
        gf.drawImage(cleanSquare1024, 72, 72, 288, 288, null);
        gf.dispose();

        int seamX = 73;
        for (int x = seamX - 1; x >= 0; x--) {
            double k = seamX - x;
            for (int y = 0; y < fgSize; y++) {
                double frac = clamp((y - 100.0) / 215.0, 0.0, 1.0);
                double slope = lerp(2.55, 0.52, frac);
                double sy = y + k * slope + 0.012 * k * k * (1.0 - frac * 0.65);
                fgOpaque.setRGB(x, y, sampleBilinear(fgOpaque, seamX + 1, sy));
            }
        }
        BufferedImage fgTransparent = toTransparentForeground(fgOpaque);
        ImageIO.write(fgTransparent, "PNG", new File("app/src/main/res/drawable-nodpi/ic_launcher_foreground_img.png"));

        // Remove stale separate round foreground if unused
        new File("app/src/main/res/drawable-nodpi/ic_launcher_round_foreground_img.png").delete();

        // 4. Legacy mipmaps: exact curvy-box ic_launcher.png + seamless Circle ic_launcher_round.png
        BufferedImage circle512 = renderCircleViewport(fgTransparent, 512);
        writeMipmaps(squircle512, circle512, "mipmap-mdpi", 48);
        writeMipmaps(squircle512, circle512, "mipmap-hdpi", 72);
        writeMipmaps(squircle512, circle512, "mipmap-xhdpi", 96);
        writeMipmaps(squircle512, circle512, "mipmap-xxhdpi", 144);
        writeMipmaps(squircle512, circle512, "mipmap-xxxhdpi", 192);

        System.out.println("Exported exact 1:1 original curvy logo + seamless adaptive Circle/Box mipmaps!");
    }

    private static BufferedImage renderCircleViewport(BufferedImage fg432, int outSize) {
        BufferedImage out = new BufferedImage(outSize, outSize, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setClip(new Ellipse2D.Double(0, 0, outSize, outSize));
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, outSize, outSize);
        g.drawImage(fg432, 0, 0, outSize, outSize, 72, 72, 360, 360, null);
        g.dispose();
        return out;
    }

    private static BufferedImage scaleSquare(BufferedImage src, int size) {
        BufferedImage out = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.drawImage(src, 0, 0, size, size, null);
        g.dispose();
        return out;
    }

    private static void writeMipmaps(BufferedImage squircleSrc, BufferedImage circleSrc, String folder, int size) throws Exception {
        new File("app/src/main/res/" + folder).mkdirs();
        ImageIO.write(scaleSquare(squircleSrc, size), "PNG", new File("app/src/main/res/" + folder + "/ic_launcher.png"));
        ImageIO.write(scaleSquare(circleSrc, size), "PNG", new File("app/src/main/res/" + folder + "/ic_launcher_round.png"));
    }

    private static BufferedImage toTransparentForeground(BufferedImage opaque) {
        int w = opaque.getWidth(), h = opaque.getHeight();
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int rgb = opaque.getRGB(x, y);
                int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
                int minC = Math.min(r, Math.min(g, b));
                int maxC = Math.max(r, Math.max(g, b));
                int sat = maxC - minC;
                int mean = (r + g + b) / 3;
                if (mean >= 249 && sat <= 10) {
                    out.setRGB(x, y, 0x00000000);
                } else if (mean >= 210 && sat <= 40) {
                    float a = (float) clamp((252.0 - minC) / 52.0, 0.0, 1.0);
                    int ai = Math.round(a * 255f);
                    int nr = ai > 0 ? Math.max(0, Math.min(255, Math.round((r - 255f * (1f - a)) / a))) : r;
                    int ng = ai > 0 ? Math.max(0, Math.min(255, Math.round((g - 255f * (1f - a)) / a))) : g;
                    int nb = ai > 0 ? Math.max(0, Math.min(255, Math.round((b - 255f * (1f - a)) / a))) : b;
                    out.setRGB(x, y, (ai << 24) | (nr << 16) | (ng << 8) | nb);
                } else {
                    out.setRGB(x, y, 0xFF000000 | (r << 16) | (g << 8) | b);
                }
            }
        }
        return out;
    }

    private static int sampleBilinear(BufferedImage img, int x, double y) {
        int h = img.getHeight();
        if (y < 0 || y >= h - 1) return 0xFFFFFFFF;
        int y0 = (int) Math.floor(y);
        int y1 = Math.min(h - 1, y0 + 1);
        double t = y - y0;
        int c0 = img.getRGB(x, y0), c1 = img.getRGB(x, y1);
        int r = (int) Math.round(((c0 >> 16) & 0xFF) * (1 - t) + ((c1 >> 16) & 0xFF) * t);
        int g = (int) Math.round(((c0 >> 8) & 0xFF) * (1 - t) + ((c1 >> 8) & 0xFF) * t);
        int b = (int) Math.round((c0 & 0xFF) * (1 - t) + (c1 & 0xFF) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private static double lerp(double a, double b, double t) { return a + (b - a) * t; }
    private static double clamp(double v, double lo, double hi) { return Math.max(lo, Math.min(hi, v)); }

    private static boolean isDarkCorner(int rgb) {
        int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
        return r < 95 && g < 95 && b < 95 && Math.abs(r - g) < 25 && Math.abs(g - b) < 25;
    }

    private static boolean isNearOuter(boolean[][] outer, int x, int y, int s, int rad) {
        for (int dy = -rad; dy <= rad; dy++) {
            for (int dx = -rad; dx <= rad; dx++) {
                int nx = x + dx, ny = y + dy;
                if (nx >= 0 && nx < s && ny >= 0 && ny < s && outer[ny][nx]) return true;
            }
        }
        return false;
    }
}
