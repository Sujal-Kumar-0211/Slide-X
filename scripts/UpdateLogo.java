import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayDeque;
import javax.imageio.ImageIO;

/**
 * Cleans black corners from slide-x-logo.png and crops tightly to the glossy green arrow + swoosh
 * artwork so every launcher icon, in-app hero logo, and Play Store icon looks full, bold, and
 * completely free of stray white edge borders.
 */
public class UpdateLogo {
    public static void main(String[] args) throws Exception {
        BufferedImage src = ImageIO.read(new File("attachments/f190bfc0-c4b9-40ea-8a22-a3ef7ceaac7d/slide-x-logo.png"));
        int w = src.getWidth(), h = src.getHeight();

        // Downscale cleanly to 1024x1024 first for fast pixel cleanup
        BufferedImage scaled = new BufferedImage(1024, 1024, BufferedImage.TYPE_INT_ARGB);
        Graphics2D gs = scaled.createGraphics();
        gs.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        gs.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        gs.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        gs.drawImage(src, 0, 0, 1024, 1024, null);
        gs.dispose();

        int s = 1024;
        boolean[][] outerBlack = new boolean[s][s];
        ArrayDeque<int[]> q = new ArrayDeque<>();
        int[][] corners = {{0, 0}, {s - 1, 0}, {0, s - 1}, {s - 1, s - 1}};
        for (int[] c : corners) {
            if (isDark(scaled.getRGB(c[0], c[1]))) {
                outerBlack[c[1]][c[0]] = true;
                q.add(c);
            }
        }
        int[] dx = {1, -1, 0, 0}, dy = {0, 0, 1, -1};
        while (!q.isEmpty()) {
            int[] p = q.poll();
            for (int i = 0; i < 4; i++) {
                int nx = p[0] + dx[i], ny = p[1] + dy[i];
                if (nx >= 0 && nx < s && ny >= 0 && ny < s && !outerBlack[ny][nx] && isDark(scaled.getRGB(nx, ny))) {
                    outerBlack[ny][nx] = true;
                    q.add(new int[]{nx, ny});
                }
            }
        }

        // Replace outer black + anti-aliased gray rim cleanly with pure white
        BufferedImage whiteBase = new BufferedImage(s, s, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < s; y++) {
            for (int x = 0; x < s; x++) {
                int rgb = scaled.getRGB(x, y);
                int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
                int sat = Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b));
                int maxC = Math.max(r, Math.max(g, b));
                if (outerBlack[y][x] || (isNearOuter(outerBlack, x, y, s, 6) && sat < 26 && maxC < 245)) {
                    whiteBase.setRGB(x, y, 0xFFFFFFFF);
                } else {
                    whiteBase.setRGB(x, y, 0xFF000000 | (rgb & 0xFFFFFF));
                }
            }
        }

        // Find exact green art bounds (ignore near-white pixels) so we fill the icon boldly with zero gap!
        int minX = s, minY = s, maxX = 0, maxY = 0;
        for (int y = 0; y < s; y++) {
            for (int x = 0; x < s; x++) {
                int rgb = whiteBase.getRGB(x, y);
                int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
                if (Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b)) > 18 || (r + g + b) / 3 < 230) {
                    if (x < minX) minX = x;
                    if (y < minY) minY = y;
                    if (x > maxX) maxX = x;
                    if (y > maxY) maxY = y;
                }
            }
        }
        System.out.println("Logo green art bounds: (" + minX + "," + minY + ") -> (" + maxX + "," + maxY + ")");

        // Crop slightly around the art, keeping left swoosh flush to the left edge so it bleeds naturally!
        int cropTop = Math.max(0, minY - 90);
        int cropBot = Math.min(s - 1, maxY + 90);
        int cropRight = Math.min(s - 1, maxX + 80);
        int cropLeft = 0; // Keep swoosh attached seamlessly to left edge!
        int cw = cropRight - cropLeft + 1;
        int ch = cropBot - cropTop + 1;
        int side = Math.max(cw, ch);

        // Build clean full-bleed white square containing full bold logo art (zero white outer border lines!)
        BufferedImage fullBleed = new BufferedImage(512, 512, BufferedImage.TYPE_INT_ARGB);
        Graphics2D gf = fullBleed.createGraphics();
        gf.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        gf.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        gf.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        gf.setColor(Color.WHITE);
        gf.fillRect(0, 0, 512, 512);
        // Scale so artwork fills width cleanly flush left -> right (no thin white margin!)
        double scale = 512.0 / side;
        int dw = (int) Math.round(cw * scale);
        int dh = (int) Math.round(ch * scale);
        int ox = 0; // Left swoosh bleeds right to edge!
        int oy = (512 - dh) / 2;
        gf.drawImage(whiteBase, ox, oy, ox + dw, oy + dh, cropLeft, cropTop, cropRight + 1, cropBot + 1, null);
        gf.dispose();

        // 1. Play Store 512x512 full-bleed opaque square (Play Store auto-applies curvy rounded edges!)
        ImageIO.write(fullBleed, "PNG", new File("assets_out/play_store_512.png"));

        // 2. Curvy Rounded-Box Squircle (NO outer white stroke, pure transparent outside corners, 23% radius!)
        BufferedImage squircle = new BufferedImage(512, 512, BufferedImage.TYPE_INT_ARGB);
        Graphics2D gq = squircle.createGraphics();
        gq.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        gq.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        double arc = 512 * 0.23 * 2.0;
        gq.setClip(new RoundRectangle2D.Double(0, 0, 512, 512, arc, arc));
        gq.drawImage(fullBleed, 0, 0, 512, 512, null);
        gq.dispose();

        ImageIO.write(squircle, "PNG", new File("app/src/main/res/drawable/ic_logo_squircle.png"));
        ImageIO.write(squircle, "PNG", new File("download-page/logo.png"));

        // 3. Adaptive foreground backup (kept clean & large)
        ImageIO.write(fullBleed, "PNG", new File("app/src/main/res/drawable/ic_launcher_foreground_img.png"));

        // 4. Legacy mipmap squircle launcher icons (full curvy rounded-box shape!)
        writeMipmap(squircle, "mipmap-mdpi", 48);
        writeMipmap(squircle, "mipmap-hdpi", 72);
        writeMipmap(squircle, "mipmap-xhdpi", 96);
        writeMipmap(squircle, "mipmap-xxhdpi", 144);
        writeMipmap(squircle, "mipmap-xxxhdpi", 192);

        System.out.println("Exported full-bleed squircle logos cleanly!");
    }

    private static void writeMipmap(BufferedImage src, String folder, int size) throws Exception {
        new File("app/src/main/res/" + folder).mkdirs();
        BufferedImage out = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.drawImage(src, 0, 0, size, size, null);
        g.dispose();
        ImageIO.write(out, "PNG", new File("app/src/main/res/" + folder + "/ic_launcher.png"));
        ImageIO.write(out, "PNG", new File("app/src/main/res/" + folder + "/ic_launcher_round.png"));
    }

    private static boolean isDark(int rgb) {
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
