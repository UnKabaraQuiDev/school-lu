package lu.kbra.school_lu.common;

import java.awt.geom.Rectangle2D;

public record Rect(double x, double y, double width, double height) {
	public double right() {
		return this.x + this.width;
	}

	public double bottom() {
		return this.y + this.height;
	}

	public Rectangle2D shape() {
		return new Rectangle2D.Double(this.x, this.y, this.width, this.height);
	}

	public Rect intersect(final Rect other) {
		final double left = Math.max(this.x, other.x);
		final double top = Math.max(this.y, other.y);
		return new Rect(left,
				top,
				Math.max(0, Math.min(this.right(), other.right()) - left),
				Math.max(0, Math.min(this.bottom(), other.bottom()) - top));
	}

	public double area() {
		return this.width * this.height;
	}

	public boolean crossesWidth(final Rect parent) {
		return this.area() > 0 && this.x <= parent.x + 1e-5 && this.right() >= parent.right() - 1e-5;
	}

	public boolean crossesHeight(final Rect parent) {
		return this.area() > 0 && this.y <= parent.y + 1e-5 && this.bottom() >= parent.bottom() - 1e-5;
	}
}
