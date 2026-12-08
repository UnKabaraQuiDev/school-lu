package lu.kbra.school_lu;

import java.awt.geom.Rectangle2D;

public record Rect(double x, double y, double width, double height) {
    public double right() { return x + width; }
    public double bottom() { return y + height; }

    public Rectangle2D shape() {
        return new Rectangle2D.Double(x, y, width, height);
    }

    public Rect intersect(Rect other) {
        double left = Math.max(x, other.x);
        double top = Math.max(y, other.y);
        return new Rect(left, top, Math.max(0, Math.min(right(), other.right()) - left),
                Math.max(0, Math.min(bottom(), other.bottom()) - top));
    }

    public double area() { return width * height; }

    public boolean crossesWidth(Rect parent) {
        return area() > 0 && x <= parent.x + 1e-5 && right() >= parent.right() - 1e-5;
    }

    public boolean crossesHeight(Rect parent) {
        return area() > 0 && y <= parent.y + 1e-5 && bottom() >= parent.bottom() - 1e-5;
    }
}
