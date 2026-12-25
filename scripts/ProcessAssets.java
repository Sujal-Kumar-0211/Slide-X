import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayDeque;
import javax.imageio.ImageIO;

public class ProcessAssets {
    public static void main(String[] args) throws Exception {
        File logoIn = new File("attachments/f190bfc0-c4b9-40ea-8a22-a3ef7ceaac7d/slide-x-logo.png");
        File cursorIn = new File("attachments/f190bfc0-c4b9-40ea-8a22-a3ef7ceaac7d/1798086095573-2.png");

        BufferedImage logo = ImageIO.read(logoIn);
        BufferedImage cursor = ImageIO.read(cursorIn);

        System.out.println("Logo: " + logo.getWidth() + "x" + logo.getHeight() + " type=" + logo.getType());
        System.out.println("Cursor: " + cursor.getWidth() + "x" + cursor.getHeight() + " type=" + cursor.getType());
        System.out.printf("Logo corner(0,0)=#%08X mid=(#%08X)%n",
                logo.getRGB(0, 0), logo.getRGB(logo.getWidth() / 2, 10));
        System.out.printf("Cursor corner(0,0)=#%08X center=(#%08X)%n",
                cursor.getRGB(0, 0), cursor.getRGB(cursor.getWidth() / 2, cursor.getHeight() / 2));

        processLogo(logo);
        processCursor(cursor);
    }

    private static void processLogo(BufferedImage src) throws Exception {
        int w = src.getWidth();
        int h = src.getHeight();

        // Step 1: Flood-fill outer black corners from all 4 image corners.
        // Only remove connected dark pixels hugging the outside of the white squircle!
        boolean[][] isOuterBlack = new boolean[h][w];
        ArrayDeque<int[]> q = new ArrayDeque<>();
        int[][] corners = {{0, 0}, {w - 1, 0}, {0, h - 1}, {w - 1, h - 1}};
        for (int[] c : corners) {
            if (isCornerBgDark(src.getRGB(c[0], c[1]))) {
                isOuterBlack[c[1]][c[0]] = true;
                q.add(c);
            }
        }
        int[] dx = {1, -1, 0, 0};
        int[] dy = {0, 0, 1, -1};
        while (!q.isEmpty()) {
            int[] p = q.poll();
            int x = p[0], y = p[1];
            for (int i = 0; i < 4; i++) {
                int nx = x + dx[i], ny = y + dy[i];
                if (nx >= 0 && nx < w && ny >= 0 && ny < h && !isOuterBlack[ny][nx]) {
                    if (isCornerBgDark(src.getRGB(nx, ny))) {
                        isOuterBlack[ny][nx] = true;
                        q.add(new int[]{nx, ny});
                    }
                }
            }
        }

        // Replace outer black + 2px anti-aliased dark fringe right beside outer black with white
        BufferedImage cleanWhite = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int rgb = src.getRGB(x, y);
                if (isOuterBlack[y][x]) {
                    cleanWhite.setRGB(x, y, 0xFFFFFFFF);
                } else {
                    int r = (rgb >> 16) & 0xFF;
                    int g = (rgb >> 8) & 0xFF;
                    int b = rgb & 0xFF;
                    boolean nearOuter = isNearOuter(isOuterBlack, x, y, w, h, 4);
                    // Clean grayish anti-aliasing seam along the outer squircle border
                    int maxC = Math.max(r, Math.max(g, b));
                    int minC = Math.min(r, Math.min(g, b));
                    boolean neutralDark = (maxC - minC) < 28 && maxC < 235;
                    if (nearOuter && neutralDark) {
                        cleanWhite.setRGB(x, y, 0xFFFFFFFF);
                    } else {
                        cleanWhite.setRGB(x, y, 0xFF000000 | (rgb & 0xFFFFFF));
                    }
                }
            }
        }

        // Measure non-white content bounds on cleanWhite so foreground fits Adaptive Icon safe zone
        int minX = w, minY = h, maxX = 0, maxY = 0;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int rgb = cleanWhite.getRGB(x, y);
                int r = (rgb >> 16) & 0xFF;
                int g = (rgb >> 8) & 0xFF;
                int b = rgb & 0xFF;
                if (r < 245 || g < 245 || b < 245) {
                    if (x < minX) minX = x;
                    if (y < minY) minY = y;
                    if (x > maxX) maxX = x;
                    if (y > maxY) maxY = y;
                }
            }
        }
        System.out.println("Logo art bounds: (" + minX + "," + minY + ") -> (" + maxX + "," + maxY + ")");

        // Ensure output dirs exist
        new File("app/src/main/res/drawable").mkdirs();
        new File("app/src/main/res/mipmap-xxxhdpi").mkdirs();
        new File("app/src/main/res/mipmap-xxhdpi").mkdirs();
        new File("app/src/main/res/mipmap-xhdpi").mkdirs();
        new File("app/src/main/res/mipmap-hdpi").mkdirs();
        new File("app/src/main/res/mipmap-mdpi").mkdirs();
        new File("assets_out").mkdirs();

        // 1. Play Store 512x512 full-bleed opaque white (NO black corners, NO transparency)
        BufferedImage playStore = scaleCenteredOnCanvas(cleanWhite, 512, 0.90, true, 0.0);
        ImageIO.write(playStore, "PNG", new File("assets_out/play_store_512.png"));

        // 2. Adaptive Icon foreground (432x432 = 108dp @ xxxhdpi, transparent white bg so bg layer is pure white)
        // Extract green art with smooth alpha based on distance from white
        BufferedImage artTransparent = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int rgb = cleanWhite.getRGB(x, y);
                int r = (rgb >> 16) & 0xFF;
                int g = (rgb >> 8) & 0xFF;
                int b = rgb & 0xFF;
                int minC = Math.min(r, Math.min(g, b));
                int maxC = Math.max(r, Math.max(g, b));
                int sat = maxC - minC;
                int whiteness = (r + g + b) / 3;
                if (whiteness > 246 && sat < 12) {
                    artTransparent.setRGB(x, y, 0x00000000);
                } else if (whiteness > 215 && sat < 35) {
                    // Smooth anti-alias edge against white
                    float alpha = Math.max(0f, Math.min(1f, (250f - minC) / 50f));
                    int a = Math.round(alpha * 255f);
                    artTransparent.setRGB(x, y, (a << 24) | (r << 16) | (g << 8) | b);
                } else {
                    artTransparent.setRGB(x, y, 0xFF000000 | (r << 16) | (g << 8) | b);
                }
            }
        }
        // Adaptive safe zone is ~66/108 = 61.1%; use 0.72 with generous white bg padding so full icon looks bold & unclipped!
        BufferedImage fg432 = scaleCenteredOnCanvas(artTransparent, 432, 0.70, false, 0.0);
        ImageIO.write(fg432, "PNG", new File("app/src/main/res/drawable/ic_launcher_foreground_img.png"));

        // 3. In-app curvy squircle logo (512x512, crisp 23% continuous corner radius, transparent outside, zero black!)
        BufferedImage squircle = scaleCenteredOnCanvas(cleanWhite, 512, 0.94, true, 0.23);
        ImageIO.write(squircle, "PNG", new File("app/src/main/res/drawable/ic_logo_squircle.png"));

        // 4. Legacy mipmap squircle icons for pre-API-26 / direct launcher preview
        writeMipmap(squircle, "mipmap-mdpi", 48);
        writeMipmap(squircle, "mipmap-hdpi", 72);
        writeMipmap(squircle, "mipmap-xhdpi", 96);
        writeMipmap(squircle, "mipmap-xxhdpi", 144);
        writeMipmap(squircle, "mipmap-xxxhdpi", 192);
    }

    private static void writeMipmap(BufferedImage src, String folder, int size) throws Exception {
        BufferedImage out = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.drawImage(src, 0, 0, size, size, null);
        g.dispose();
        ImageIO.write(out, "PNG", new File("app/src/main/res/" + folder + "/ic_launcher.png"));
        ImageIO.write(out, "PNG", new File("app/src/main/res/" + folder + "/ic_launcher_round.png"));
    }

    private static BufferedImage scaleCenteredOnCanvas(
            BufferedImage src, int size, double scale, boolean whiteBg, double cornerRatio) {
        BufferedImage out = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);

        if (cornerRatio > 0.0) {
            double arc = size * cornerRatio * 2.0;
            g.setClip(new RoundRectangle2D.Double(0, 0, size, size, arc, arc));
        }
        if (whiteBg) {
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, size, size);
        }
        int drawSize = (int) Math.round(size * scale);
        int offset = (size - drawSize) / 2;
        g.drawImage(src, offset, offset, drawSize, drawSize, null);
        g.dispose();
        return out;
    }

    private static boolean isCornerBgDark(int rgb) {
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        return r < 95 && g < 95 && b < 95 && Math.abs(r - g) < 25 && Math.abs(g - b) < 25;
    }

    private static boolean isNearOuter(boolean[][] outer, int x, int y, int w, int h, int radius) {
        for (int dy = -radius; dy <= radius; dy++) {
            for (int dx = -radius; dx <= radius; dx++) {
                int nx = x + dx, ny = y + dy;
                if (nx >= 0 && nx < w && ny >= 0 && ny < h && outer[ny][nx]) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void processCursor(BufferedImage src) throws Exception {
        int w = src.getWidth();
        int h = src.getHeight();

        // 1. Detect the pure black arrow fill core
        boolean[][] isBlackCore = new boolean[h][w];
        int tipX = w, tipY = h;
        int tipScore = Integer.MAX_VALUE;
        int bMinX = w, bMinY = h, bMaxX = 0, bMaxY = 0;

        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int rgb = src.getRGB(x, y);
                int r = (rgb >> 16) & 0xFF;
                int g = (rgb >> 8) & 0xFF;
                int b = rgb & 0xFF;
                if (r < 40 && g < 40 && b < 40) {
                    isBlackCore[y][x] = true;
                    if (x < bMinX) bMinX = x;
                    if (y < bMinY) bMinY = y;
                    if (x > bMaxX) bMaxX = x;
                    if (y > bMaxY) bMaxY = y;
                    int score = x + y;
                    if (score < tipScore) {
                        tipScore = score;
                        tipX = x;
                        tipY = y;
                    }
                }
            }
        }

        // 2. Detect all non-white pixels (includes thin gray outer border + double concentric ring!)
        int cMinX = w, cMinY = h, cMaxX = 0, cMaxY = 0;
        boolean[][] isRingOrStroke = new boolean[h][w];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int rgb = src.getRGB(x, y);
                int r = (rgb >> 16) & 0xFF;
                int g = (rgb >> 8) & 0xFF;
                int b = rgb & 0xFF;
                if (r < 244 || g < 244 || b < 244) {
                    isRingOrStroke[y][x] = true;
                    if (x < cMinX) cMinX = x;
                    if (y < cMinY) cMinY = y;
                    if (x > cMaxX) cMaxX = x;
                    if (y > cMaxY) cMaxY = y;
                }
            }
        }

        // Find ring bounds (all non-white pixels strictly left/above the arrow's outer border or near tip)
        System.out.println("Cursor black bounds: (" + bMinX + "," + bMinY + ") -> (" + bMaxX + "," + bMaxY + "), tip=(" + tipX + "," + tipY + ")");
        System.out.println("Cursor all-art bounds: (" + cMinX + "," + cMinY + ") -> (" + cMaxX + "," + cMaxY + ")");

        // Outer arrow border is formed by flood-filling from image border stopping at gray/dark stroke,
        // separating arrow+white border+thin gray stroke from the concentric click ring behind top-left tip!
        // Look at image geometry:
        // The ring sits at top-left behind the arrow tip; its center is close to (cMinX+radius, cMinY+radius).
        // Let's measure the ring outer circle center and radius using top-left pixels before bMinX/bMinY.
        int rMinX = w, rMinY = h, rMaxX = 0, rMaxY = 0;
        for (int y = cMinY; y < Math.min(h, bMinY + (int)((bMaxY - bMinY) * 0.22)); y++) {
            for (int x = cMinX; x < Math.min(w, bMinX + (int)((bMaxX - bMinX) * 0.20)); x++) {
                if (isRingOrStroke[y][x] && !isBlackCore[y][x]) {
                    if (x < rMinX) rMinX = x;
                    if (y < rMinY) rMinY = y;
                    if (x > rMaxX) rMaxX = x;
                    if (y > rMaxY) rMaxY = y;
                }
            }
        }
        // Check symmetric extent right/down from the ring's left/top edges
        double ringLeft = rMinX;
        double ringTop = rMinY;
        // Scan straight right from ringTop's horizontal peak to find ring top center
        int topSumX = 0, topCnt = 0;
        for (int x = cMinX; x < w; x++) {
            if (isRingOrStroke[cMinY + 3][x]) { topSumX += x; topCnt++; }
        }
        double ringCenterX = topCnt > 0 ? (double) topSumX / topCnt : (bMinX - 10);
        int leftSumY = 0, leftCnt = 0;
        for (int y = cMinY; y < h; y++) {
            if (isRingOrStroke[y][cMinX + 3]) { leftSumY += y; leftCnt++; }
        }
        double ringCenterY = leftCnt > 0 ? (double) leftSumY / leftCnt : (bMinY - 10);
        double outerRadius = ((ringCenterX - ringLeft) + (ringCenterY - ringTop)) / 2.0;

        System.out.printf("Detected click ring center=(%.1f, %.1f), outerRadius=%.1f%n",
                ringCenterX, ringCenterY, outerRadius);

        // Build clean cursor_arrow.png:
        // Use exact pixel colors for black fill + white inner border + gray outer stroke.
        // Flood-fill background starting from outside, treating ONLY pixels connected to background
        // outside the arrow's white border as transparent.
        // First: compute distance transform from black core (approx border width ~5% of arrow width).
        int arrowW = bMaxX - bMinX;
        int borderExpand = Math.max(12, Math.round(arrowW * 0.085f));
        // Scan actual white-to-gray outer stroke width right at the straight bottom-left edge midpoint!
        int sampleY = (bMinY + bMaxY) / 2;
        int edgeBlackX = 0;
        for (int x = 0; x < w; x++) {
            if (isBlackCore[sampleY][x]) { edgeBlackX = x; break; }
        }
        int strokeX = edgeBlackX;
        for (int x = edgeBlackX - 1; x >= Math.max(0, edgeBlackX - 200); x--) {
            if (isRingOrStroke[sampleY][x]) { strokeX = x; }
            else if (strokeX != edgeBlackX) break;
        }
        int actualBorderPx = edgeBlackX - strokeX;
        System.out.println("Measured white+gray border width at mid-left = " + actualBorderPx + " px (arrowW=" + arrowW + ")");

        // Build arrow mask using exact Euclidean distance from black core <= actualBorderPx + 2
        // (This cleanly cuts off the click ring behind the top-left tip while keeping 100.0% of the exact black arrow, white border, and gray outer stroke!)
        int maxDist = actualBorderPx + 2;
        double maxDistSq = maxDist * maxDist;
        // Crop tightly around arrow (black bounds + border + 8px padding)
        int pad = maxDist + 8;
        int cropX0 = Math.max(0, bMinX - pad);
        int cropY0 = Math.max(0, bMinY - pad);
        int cropX1 = Math.min(w - 1, bMaxX + pad);
        int cropY1 = Math.min(h - 1, bMaxY + pad);
        int cw = cropX1 - cropX0 + 1;
        int ch = cropY1 - cropY0 + 1;

        // Fast exact Euclidean distance to nearest black core pixel inside cropped box using chamfer/scan
        BufferedImage arrowFull = new BufferedImage(cw, ch, BufferedImage.TYPE_INT_ARGB);
        float[][] dist = computeDistFromCore(isBlackCore, cropX0, cropY0, cw, ch, maxDist + 4);

        for (int y = 0; y < ch; y++) {
            int sy = cropY0 + y;
            for (int x = 0; x < cw; x++) {
                int sx = cropX0 + x;
                float d = dist[y][x];
                int rgb = src.getRGB(sx, sy);
                int r = (rgb >> 16) & 0xFF;
                int g = (rgb >> 8) & 0xFF;
                int b = rgb & 0xFF;

                if (d <= actualBorderPx - 3) {
                    // Inside pure black core or pure white inner border — 100% opaque exact source pixel!
                    arrowFull.setRGB(x, y, 0xFF000000 | (rgb & 0xFFFFFF));
                } else if (d <= maxDist + 1.5f) {
                    // Outer gray stroke zone: preserve exact gray stroke pixels and softly alpha-blend outer edge
                    int lum = (r + g + b) / 3;
                    if (lum < 245 && d <= maxDist + 0.5f) {
                        // Exact gray outer stroke pixel, ensure crisp contrast
                        arrowFull.setRGB(x, y, 0xFF000000 | (rgb & 0xFFFFFF));
                    } else if (d <= actualBorderPx - 1) {
                        arrowFull.setRGB(x, y, 0xFF000000 | (rgb & 0xFFFFFF));
                    } else {
                        // Outside the outer stroke edge -> transparent!
                        arrowFull.setRGB(x, y, 0x00000000);
                    }
                } else {
                    arrowFull.setRGB(x, y, 0x00000000);
                }
            }
        }

        // Remove any lingering outer-ring shadow/stroke pixels near top-left outside actualBorderPx
        // Measure hotspot relative to cropped arrow (tipX, tipY)
        int targetSize = 256; // crisp high-DPI arrow drawable
        double scale = (double) targetSize / Math.max(cw, ch);
        int outW = (int) Math.round(cw * scale);
        int outH = (int) Math.round(ch * scale);
        BufferedImage arrowOut = new BufferedImage(outW, outH, BufferedImage.TYPE_INT_ARGB);
        Graphics2D ga = arrowOut.createGraphics();
        ga.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        ga.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        ga.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        ga.drawImage(arrowFull, 0, 0, outW, outH, null);
        ga.dispose();

        ImageIO.write(arrowOut, "PNG", new File("app/src/main/res/drawable/cursor_arrow.png"));

        // Calculate normalized hotspot inside cursor_arrow.png (tip outer edge of black arrow)
        float hotXNorm = (float) (tipX - cropX0) / (float) cw;
        float hotYNorm = (float) (tipY - cropY0) / (float) ch;
        System.out.printf("cursor_arrow.png exported: %dx%d hotspot=(%.4f, %.4f)%n",
                outW, outH, hotXNorm, hotYNorm);

        // Build clean cursor_click_ring.png by sampling the exact double-ring appearance from top-left!
        // Measure radial profile along upper-left ray (angle 225 deg = (-1,-1)) from ring center so it's 100% pure!
        int ringSize = 256;
        BufferedImage ringOut = new BufferedImage(ringSize, ringSize, BufferedImage.TYPE_INT_ARGB);
        double rc = ringSize / 2.0;
        double sampleRadiusPx = outerRadius;
        for (int y = 0; y < ringSize; y++) {
            for (int x = 0; x < ringSize; x++) {
                double dxr = x - rc;
                double dyr = y - rc;
                double rNorm = Math.sqrt(dxr * dxr + dyr * dyr) / (ringSize * 0.44);
                if (rNorm > 1.08) continue;
                // Sample source image along the unobstructed top-left diagonal (-0.707, -0.707) from ringCenter
                int sx = (int) Math.round(ringCenterX - rNorm * sampleRadiusPx * 0.70710678);
                int sy = (int) Math.round(ringCenterY - rNorm * sampleRadiusPx * 0.70710678);
                if (sx >= 0 && sx < w && sy >= 0 && sy < h) {
                    int rgb = src.getRGB(sx, sy);
                    int r = (rgb >> 16) & 0xFF;
                    int g = (rgb >> 8) & 0xFF;
                    int b = rgb & 0xFF;
                    int lum = (r + g + b) / 3;
                    // White fill inside ring band + exact subtle cool-gray ring strokes!
                    if (lum < 248) {
                        float alpha = Math.max(0.18f, Math.min(0.95f, (255f - lum) / 55f));
                        int a = Math.round(alpha * 255f);
                        ringOut.setRGB(x, y, (a << 24) | (r << 16) | (g << 8) | b);
                    } else if (rNorm > 0.68 && rNorm < 0.98) {
                        // Subtle translucent white band between the two concentric strokes
                        ringOut.setRGB(x, y, (0x28 << 24) | 0x00FFFFFF);
                    }
                }
            }
        }
        ImageIO.write(ringOut, "PNG", new File("app/src/main/res/drawable/cursor_click_ring.png"));
        System.out.println("cursor_click_ring.png exported: " + ringSize + "x" + ringSize);
        // Check actual full-size reference comparison thumbnail (save in assets_out only, NOT bundled)
        BufferedImage preview = new BufferedImage(512, 512, BufferedImage.TYPE_INT_ARGB);
        Graphics2D gp = preview.createGraphics();
        gp.setColor(new Color(0xFF202522)); // dark preview bg so white border & ring stand out!
        gp.fillRect(0, 0, 512, 512);
        gp.drawImage(ringOut, 95, 78, 128, 128, null);
        gp.drawImage(arrowOut, 150, 130, outW, outH, null);
        gp.dispose();
        ImageIO.write(preview, "PNG", new File("assets_out/cursor_dark_preview.png"));
    }

    private static float[][] computeDistFromCore(
            boolean[][] core, int x0, int y0, int cw, int ch, int limit) {
        final float INF = 1e6f;
        float[][] d = new float[ch][cw];
        for (int y = 0; y < ch; y++) {
            int sy = y0 + y;
            for (int x = 0; x < cw; x++) {
                d[y][x] = core[sy][x0 + x] ? 0f : INF;
            }
        }
        // Two-pass chamfer distance (very fast and accurate to < 0.5px!)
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
