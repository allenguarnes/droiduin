import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

/**
 * Writes the drawables test APK's PNGs into the resource directory given as the argument
 * (run with {@code java GenImages.java <dir>}): density variants of a dot, an mdpi-only
 * square, a grayscale icon mask, a 2x2 checker, a nine-patch source and a 144x144 icon for decode timing.
 */
public class GenImages {
    public static void main(String[] args) throws Exception {
        File res = new File(args[0]);
        solid(res, "drawable-mdpi/dot.png", 4, 0xFFFF0000);
        solid(res, "drawable-xhdpi/dot.png", 8, 0xFF00FF00);
        solid(res, "drawable-mdpi/only_mdpi.png", 5, 0xFF0000FF);

        // An 8x8 grayscale mask: the right half is the icon.
        BufferedImage mask = new BufferedImage(8, 8, BufferedImage.TYPE_BYTE_GRAY);
        for (int y = 0; y < 8; y++) {
            for (int x = 4; x < 8; x++) {
                mask.setRGB(x, y, 0xFFFFFFFF);
            }
        }
        write(res, "drawable-mdpi/mask.png", mask);

        BufferedImage checker = new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB);
        checker.setRGB(0, 0, 0xFF000000);
        checker.setRGB(1, 1, 0xFF000000);
        checker.setRGB(1, 0, 0xFFFFFFFF);
        checker.setRGB(0, 1, 0xFFFFFFFF);
        write(res, "drawable-nodpi/checker.png", checker);

        // 8x8 content in a 1 px nine-patch border: red, with a blue 2x2 center that is the
        // stretchable column and row (content 3..4); padding 2 px on every side.
        BufferedImage patch = new BufferedImage(10, 10, BufferedImage.TYPE_INT_ARGB);
        for (int y = 1; y <= 8; y++) {
            for (int x = 1; x <= 8; x++) {
                boolean center = x >= 4 && x <= 5 && y >= 4 && y <= 5;
                patch.setRGB(x, y, center ? 0xFF0000FF : 0xFFFF0000);
            }
        }
        for (int i = 4; i <= 5; i++) {
            patch.setRGB(i, 0, 0xFF000000); // stretch x
            patch.setRGB(0, i, 0xFF000000); // stretch y
        }
        for (int i = 3; i <= 6; i++) {
            patch.setRGB(i, 9, 0xFF000000); // content x: padding left/right 2
            patch.setRGB(9, i, 0xFF000000); // content y: padding top/bottom 2
        }
        write(res, "drawable-xhdpi/patch.9.png", patch);

        // A launcher-icon-sized image: radial shading and a ring, with alpha.
        BufferedImage icon = new BufferedImage(144, 144, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 144; y++) {
            for (int x = 0; x < 144; x++) {
                double d = Math.hypot(x - 72, y - 72);
                if (d > 70) {
                    continue;
                }
                int r = (int) (255 * x / 143.0);
                int g = (int) (255 * y / 143.0);
                int b = d > 50 && d < 58 ? 255 : (int) (128 + 127 * Math.sin(d / 6));
                icon.setRGB(x, y, 0xFF000000 | r << 16 | g << 8 | b);
            }
        }
        write(res, "drawable-nodpi/icon.png", icon);
    }

    static void solid(File res, String path, int size, int argb) throws Exception {
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                img.setRGB(x, y, argb);
            }
        }
        write(res, path, img);
    }

    static void write(File res, String path, BufferedImage img) throws Exception {
        File f = new File(res, path);
        f.getParentFile().mkdirs();
        ImageIO.write(img, "png", f);
    }
}
