import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

public class FixCursor {
    public static void main(String[] args) throws Exception {
        BufferedImage src = ImageIO.read(new File("attachments/f190bfc0-c4b9-40ea-8a22-a3ef7ceaac7d/1798086095573-2.png"));
        int w = src.getWidth(), h = src.getHeight();

        // Scan row y = 1100 (straight mid-left edge of arrow) leftward from black core to find white band & outer gray stroke
        int midY = 1100;
        int blackEdgeX = -1;
        for (int x = 0; x < w; x++) {
            int rgb = src.getRGB(x, midY);
            if (((rgb >> 16) & 0xFF) < 30 && ((rgb >> 8) & 0xFF) < 30 && (rgb & 0xFF) < 30) {
                blackEdgeX = x;
                break;
            }
        }
        System.out.println("At y=" + midY + " blackEdgeX=" + blackEdgeX);
        int outerStrokeX = blackEdgeX;
        for (int x = blackEdgeX - 1; x >= blackEdgeX - 200; x--) {
            int rgb = src.getRGB(x, midY);
            int lum = (((rgb >> 16) & 0xFF) + ((rgb >> 8) & 0xFF) + (rgb & 0xFF)) / 3;
            if (lum < 238) {
                System.out.printf("  x=%d dist=%d lum=%d rgb=#%06X%n", x, blackEdgeX - x, lum, rgb & 0xFFFFFF);
                outerStrokeX = x;
            }
        }
        int measuredBorder = blackEdgeX - outerStrokeX;
        System.out.println("Exact outer gray stroke distance from black core = " + measuredBorder + " px");

        // Build black core mask & find exact bounds + top-left tip
        boolean[][] core = new boolean[h][w];
        int bMinX = w, bMinY = h, bMaxX = 0, bMaxY = 0;
        int tipX = w, tipY = h, bestTip = Integer.MAX_VALUE;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int rgb = src.getRGB(x, y);
                int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
                if (r < 45 && g < 45 && b < 45) {
                    core[y][x] = true;
                    if (x < bMinX) bMinX = x;
                    if (y < bMinY) bMinY = y;
                    if (x > bMaxX) bMaxX = x;
                    if (y > bMaxY) bMaxY = y;
                    if (x + y < bestTip) {
                        bestTip = x + y;
                        tipX = x;
                        tipY = y;
                    }
                }
            }
        }

        // Exact crop around arrow including full white inner border + gray outer stroke + 12px safety pad
        int border = measuredBorder > 15 ? measuredBorder : 48;
        int pad = border + 12;
        int x0 = Math.max(0, bMinX - pad);
        int y0 = Math.max(0, bMinY - pad);
        int x1 = Math.min(w - 1, bMaxX + pad);
        int y1 = Math.min(h - 1, bMaxY + pad);
        int cw = x1 - x0 + 1, ch = y1 - y0 + 1;

        // Compute chamfer distance from black core
        float[][] dist = chamferDist(core, x0, y0, cw, ch);

        BufferedImage arrowFull = new BufferedImage(cw, ch, BufferedImage.TYPE_INT_ARGB);
        float innerWhiteEnd = border - 5.5f;
        float strokeEnd = border + 2.5f;
        for (int y = 0; y < ch; y++) {
            int sy = y0 + y;
            for (int x = 0; x < cw; x++) {
                int sx = x0 + x;
                float d = dist[y][x];
                if (d > strokeEnd + 2.0f) continue;

                int rgb = src.getRGB(sx, sy);
                int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
                int lum = (r + g + b) / 3;

                if (d <= 0.5f) {
                    // Pure black fill core
                    arrowFull.setRGB(x, y, 0xFF000000 | (rgb & 0xFFFFFF));
                } else if (d <= innerWhiteEnd) {
                    // Inside the crisp white border hugging the black arrow
                    // Use exact source pixels, lifting faint ring overlap on the top-left corner to pure white!
                    if (lum > 205 && sx < bMinX + 200 && sy < bMinY + 200) {
                        arrowFull.setRGB(x, y, 0xFFFFFFFF);
                    } else if (d < 8f) {
                        // Preserve exact anti-aliased black->white transition
                        arrowFull.setRGB(x, y, 0xFF000000 | (rgb & 0xFFFFFF));
                    } else {
                        arrowFull.setRGB(x, y, 0xFFFFFFFF);
                    }
                } else if (d <= strokeEnd) {
                    // Thin cool-gray outer stroke band — clean uniform stroke matching source (#C8CBD0)
                    float aa = 1f;
                    if (d > strokeEnd - 2.0f) {
                        aa = Math.max(0f, Math.min(1f, (strokeEnd + 0.5f - d) / 2.5f));
                    }
                    int a = Math.round(aa * 255f);
                    arrowFull.setRGB(x, y, (a << 24) | 0xC8CBD2);
                }
            }
        }

        // Export crisp 256px high-DPI cursor_arrow.png
        int target = 256;
        double sc = (double) target / Math.max(cw, ch);
        int outW = (int) Math.round(cw * sc);
        int outH = (int) Math.round(ch * sc);
        BufferedImage arrowOut = new BufferedImage(outW, outH, BufferedImage.TYPE_INT_ARGB);
        Graphics2D ga = arrowOut.createGraphics();
        ga.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        ga.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        ga.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        ga.drawImage(arrowFull, 0, 0, outW, outH, null);
        ga.dispose();
        ImageIO.write(arrowOut, "PNG", new File("app/src/main/res/drawable/cursor_arrow.png"));

        float hotXNorm = (float) (tipX - x0) / (float) cw;
        float hotYNorm = (float) (tipY - y0) / (float) ch;
        System.out.printf("Exported EXACT cursor_arrow.png: %dx%d border=%dpx hotspot=(%.4f, %.4f)%n",
                outW, outH, border, hotXNorm, hotYNorm);

        // Export ultra-crisp double concentric click/typing ring matching attached reference PNG!
        // Measure exact inner & outer ring radii from top-left diagonal ray starting at ringCenter (452.5, 452.5)
        double rcx = 452.5, rcy = 452.5;
        System.out.println("Sampling ring radial profile:");
        for (int ri = 100; ri <= 185; ri += 3) {
            int sx = (int) Math.round(rcx - ri * 0.7071);
            int sy = (int) Math.round(rcy - ri * 0.7071);
            int rgb = src.getRGB(sx, sy);
            int lum = (((rgb >> 16) & 0xFF) + ((rgb >> 8) & 0xFF) + (rgb & 0xFF)) / 3;
            if (lum < 250) {
                System.out.printf("  r=%d lum=%d rgb=#%06X%n", ri, lum, rgb & 0xFFFFFF);
            }
        }

        // Render clean symmetric double-ring PNG matching exact proportions of reference PNG:
        // Outer stroke ~r=1.0, inner white translucent band, inner stroke ~r=0.73 (crisp on both light & dark!)
        int rs = 256;
        BufferedImage ringOut = new BufferedImage(rs, rs, BufferedImage.TYPE_INT_ARGB);
        double rc = rs / 2.0;
        double outerR = rs * 0.44;
        double innerR = outerR * 0.73;
        double strokeHalf = rs * 0.012;
        for (int y = 0; y < rs; y++) {
            for (int x = 0; x < rs; x++) {
                double d = Math.hypot(x - rc, y - rc);
                double bandAlpha = 0.0;
                int cr = 255, cg = 255, cb = 255;

                // Translucent crisp white halo between inner and outer rings (visible on dark & light!)
                if (d >= innerR - strokeHalf && d <= outerR + strokeHalf) {
                    bandAlpha = 0.85;
                }
                // Faint soft white glow inside center
                else if (d < innerR - strokeHalf) {
                    bandAlpha = 0.14;
                }

                // Thin subtle cool lavender-gray ring strokes matching attached image (#D5D8E0)
                double dOuter = Math.abs(d - outerR);
                double dInner = Math.abs(d - innerR);
                double strokeCov = Math.max(
                        clamp01(1.3 - dOuter / strokeHalf),
                        clamp01(1.3 - dInner / strokeHalf)
                );
                if (strokeCov > 0.01) {
                    // Blend white halo with cool lavender-gray stroke
                    cr = (int) Math.round(255 * (1 - strokeCov) + 0xC6 * strokeCov);
                    cg = (int) Math.round(255 * (1 - strokeCov) + 0xCA * strokeCov);
                    cb = (int) Math.round(255 * (1 - strokeCov) + 0xD6 * strokeCov);
                    bandAlpha = Math.max(bandAlpha, 0.94 * strokeCov);
                }

                if (bandAlpha > 0.005) {
                    int a = (int) Math.round(clamp01(bandAlpha) * 255);
                    ringOut.setRGB(x, y, (a << 24) | (cr << 16) | (cg << 8) | cb);
                }
            }
        }
        ImageIO.write(ringOut, "PNG", new File("app/src/main/res/drawable/cursor_click_ring.png"));

        // Dark + light preview sheet for visual inspection
        BufferedImage preview = new BufferedImage(1024, 512, BufferedImage.TYPE_INT_ARGB);
        Graphics2D gp = preview.createGraphics();
        gp.setColor(new Color(0xFF1A221D)); // Dark left half
        gp.fillRect(0, 0, 512, 512);
        gp.setColor(Color.WHITE);           // Light right half
        gp.fillRect(512, 0, 512, 512);
        // Draw dark-side preview
        gp.drawImage(ringOut, 92, 82, 130, 130, null);
        gp.drawImage(arrowOut, 150, 130, outW, outH, null);
        // Draw light-side preview
        gp.drawImage(ringOut, 512 + 92, 82, 130, 130, null);
        gp.drawImage(arrowOut, 512 + 150, 130, outW, outH, null);
        gp.dispose();
        ImageIO.write(preview, "PNG", new File("assets_out/cursor_compare_preview.png"));

        // Also update play_store_512.png with full-bleed 1.00 scale (zero gap around left swoosh!)
        BufferedImage logo = ImageIO.read(new File("attachments/f190bfc0-c4b9-40ea-8a22-a3ef7ceaac7d/slide-x-logo.png"));
        // Use cleanWhite approach directly on 512x512 scaled output (much faster!)
        BufferedImage scaledLogo = new BufferedImage(512, 512, BufferedImage.TYPE_INT_ARGB);
        Graphics2D gl = scaledLogo.createGraphics();
        gl.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        gl.drawImage(logo, 0, 0, 512, 512, null);
        gl.dispose();
        // Clip out black corners cleanly using rounded rect inside white bg
        BufferedImage playStore = new BufferedImage(512, 512, BufferedImage.TYPE_INT_ARGB);
        Graphics2D gps = playStore.createGraphics();
        gps.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        gps.setColor(Color.WHITE);
        gps.fillRect(0, 0, 512, 512);
        gps.setClip(new RoundRectangle2D.Double(4, 4, 504, 504, 210, 210));
        gps.drawImage(scaledLogo, 0, 0, 512, 512, null);
        gps.dispose();
        ImageIO.write(playStore, "PNG", new File("assets_out/play_store_512.png"));
    }

    private static double clamp01(double v) {
        return Math.max(0.0, Math.min(1.0, v));
    }

    private static float[][] chamferDist(boolean[][] core, int x0, int y0, int cw, int ch) {
        float INF = 1e6f;
        float[][] d = new float[ch][cw];
        for (int y = 0; y < ch; y++) {
            int sy = y0 + y;
            for (int x = 0; x < cw; x++) {
                d[y][x] = core[sy][x0 + x] ? 0f : INF;
            }
        }
        float o = 1f, dg = 1.4142135f;
        for (int y = 0; y < ch; y++) {
            for (int x = 0; x < cw; x++) {
                float v = d[y][x];
                if (x > 0) v = Math.min(v, d[y][x - 1] + o);
                if (y > 0) {
                    v = Math.min(v, d[y - 1][x] + o);
                    if (x > 0) v = Math.min(v, d[y - 1][x - 1] + dg);
                    if (x < cw - 1) v = Math.min(v, d[y - 1][x + 1] + dg);
                }
                d[y][x] = v;
            }
        }
        for (int y = ch - 1; y >= 0; y--) {
            for (int x = cw - 1; x >= 0; x--) {
                float v = d[y][x];
                if (x < cw - 1) v = Math.min(v, d[y][x + 1] + o);
                if (y < ch - 1) {
                    v = Math.min(v, d[y + 1][x] + o);
                    if (x < cw - 1) v = Math.min(v, d[y + 1][x + 1] + dg);
                    if (x > 0) v = Math.min(v, d[y + 1][x - 1] + dg);
                }
                d[y][x] = v;
            }
        }
        return d;
    }
}
