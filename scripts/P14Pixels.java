import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Locale;
import javax.imageio.ImageIO;

/** Hash decoded pixels with the JDK already used by the Android runner. No image edits. */
class P14Pixels {
    private static int systemInset(int width, int height) {
        return width == 720 && height == 1560 ? 80 : 0;
    }

    // Use only for a reviewed pair depicting the same state. Never resize or overwrite either input.
    private static void compare(String before, String after, String output) throws Exception {
        BufferedImage a = ImageIO.read(new File(before)), b = ImageIO.read(new File(after));
        int width = a.getWidth(), height = a.getHeight();
        if (b.getWidth() != width || b.getHeight() != height) {
            throw new IllegalArgumentException("Viewports differ");
        }
        int inset = systemInset(width, height);
        long changed = 0, error = 0, count = (long) width * (height - 2 * inset);
        BufferedImage diff = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int y = inset; y < height - inset; y++) {
            for (int x = 0; x < width; x++) {
                int left = a.getRGB(x, y), right = b.getRGB(x, y);
                int r = Math.abs((left >> 16 & 255) - (right >> 16 & 255));
                int g = Math.abs((left >> 8 & 255) - (right >> 8 & 255));
                int blue = Math.abs((left & 255) - (right & 255));
                diff.setRGB(x, y, (r << 16) | (g << 8) | blue);
                if ((r | g | blue) != 0) changed++;
                error += r + g + blue;
            }
        }
        try (var out = Files.newOutputStream(Path.of(output), StandardOpenOption.CREATE_NEW)) {
            ImageIO.write(diff, "png", out);
        }
        System.out.printf(Locale.ROOT, "pixels=%d changed=%d meanAbsoluteRGB=%.4f inset=%d%n",
                count, changed, error / (3.0 * count), inset);
    }

    public static void main(String[] args) throws Exception {
        ImageIO.setUseCache(false);
        if (args.length == 4 && args[0].equals("--diff")) {
            compare(args[1], args[2], args[3]);
            return;
        }
        for (String path : args) {
            File file = new File(path);
            BufferedImage img = ImageIO.read(file);
            if (img == null) throw new IllegalArgumentException("Not an image: " + file);
            int width = img.getWidth(), height = img.getHeight();
            // Only the real, full-device captures include the clock and navigation bar.
            int inset = systemInset(width, height);
            MessageDigest hash = MessageDigest.getInstance("SHA-256");
            hash.update(ByteBuffer.allocate(8).putInt(width).putInt(height).array());
            ByteBuffer row = ByteBuffer.allocate(width * 4);
            int[] pixels = new int[width];
            int min = 255, max = 0;
            for (int y = inset; y < height - inset; y++) {
                img.getRGB(0, y, width, 1, pixels, 0, width);
                row.clear();
                for (int argb : pixels) {
                    row.putInt(argb);
                    int value = ((argb >>> 16 & 255) + 2 * (argb >>> 8 & 255) + (argb & 255)) / 4;
                    if ((argb >>> 24) > 0) {
                        min = Math.min(min, value);
                        max = Math.max(max, value);
                    }
                }
                hash.update(row.array());
            }
            if (max - min < 16) throw new IllegalArgumentException("Empty or near-flat frame: " + file);
            System.out.println(file.getName() + " " + width + " " + height + " " + inset + " "
                    + HexFormat.of().formatHex(hash.digest()));
        }
    }
}
