package lu.kbra.school_lu.categorizer;

import java.awt.Rectangle;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import javax.imageio.ImageIO;

import org.apache.pdfbox.rendering.ImageType;

import lu.kbra.school_lu.common.PdfPages;

final class ExamOcr {
	enum Field {
		DATE,
		SECTIONS
	}

	// Fractions of the displayed page, independent of preview zoom and render resolution.
	record Box(int page, double x, double y, double width, double height) {
		Rectangle pixels(final Rectangle area) {
			return new Rectangle(area.x + (int) Math.round(this.x * area.width),
					area.y + (int) Math.round(this.y * area.height),
					Math.max(1, (int) Math.round(this.width * area.width)),
					Math.max(1, (int) Math.round(this.height * area.height))).intersection(area);
		}

		static Box from(final int page, final Rectangle r, final Rectangle area) {
			return new Box(page,
					(r.x - area.x) / (double) area.width,
					(r.y - area.y) / (double) area.height,
					r.width / (double) area.width,
					r.height / (double) area.height);
		}
	}

	record Result(String date, Box dateBox, String sections, Box sectionBox) {
		static final Result EMPTY = new Result("", null, "", null);

		String season() {
			if (this.date.isEmpty()) {
				return "";
			}
			return switch (LocalDate.parse(this.date).getMonthValue()) {
			case 1, 2 -> "SUMMER";
			case 5, 6, 7 -> "SUMMER";
			case 9 -> "SEPTEMBER";
			default -> "";
			};
		}

		Result replace(final Field field, final Result scan) {
			if (field == Field.DATE && !scan.date.isEmpty()) {
				return new Result(scan.date, scan.dateBox, this.sections, this.sectionBox);
			}
			if (field == Field.SECTIONS && !scan.sections.isEmpty()) {
				return new Result(this.date, this.dateBox, scan.sections, scan.sectionBox);
			}
			return this;
		}

		ExamImport.Fields apply(final ExamImport.Fields values, final String namedSeason) {
			final String season = !namedSeason.isEmpty() ? namedSeason : this.season();
			return new ExamImport.Fields(this.sections.isEmpty() ? values.section() : this.sections,
					values.subject(),
					this.date.isEmpty() ? values.year() : this.date.substring(0, 4),
					season.isEmpty() ? values.season() : season,
					values.subtype(),
					values.name(),
					values.language(),
					values.type(),
					this.date.isEmpty() ? values.date() : this.date);
		}
	}

	private static final Pattern DATE = Pattern.compile(
			"""
					(?iu)(?<!\\d)(\\d{1,2})(?:\\s*[./-]\\s*(\\d{1,2})\\s*[./-]\\s*\
					|(?:er|\\.)?\\s+(janvier|januar|january|f[eé]vrier|februar[y]?|mai|may|juin|juni|june|juillet|juli|july|septembre|september)\\s+)\
					((?:19|20)?\\d{2})(?!\\d)""");

	private static int month(final java.util.regex.Matcher dates) {
		if (dates.group(2) != null) {
			return Integer.parseInt(dates.group(2));
		}
		return switch (dates.group(3).toLowerCase(Locale.ROOT)) {
		case "janvier", "januar", "january" -> 1;
		case "fevrier", "février", "februar", "february" -> 2;
		case "mai", "may" -> 5;
		case "juin", "juni", "june" -> 6;
		case "juillet", "juli", "july" -> 7;
		default -> 9;
		};
	}

	private static final Pattern LABEL = Pattern.compile("(?i)\\bsections?(?:\\(s\\))?\\s*:*");
	private static final Pattern SECTION = Pattern.compile("(?<![\\p{L}0-9-])(?i)(C[A-Z]|G[A-Z0-9]{2,3})(?:-[A-Z0-9]+)*(?![\\p{L}0-9])");

	private record Word(int start, int end, Rectangle bounds) {
	}

	private static Rectangle bounds(final List<Word> words, final int start, final int end) {
		Rectangle result = null;
		for (final Word word : words) {
			if (word.start < end && word.end > start) {
				result = result == null ? new Rectangle(word.bounds) : result.union(word.bounds);
			}
		}
		result.grow(10, 8);
		return result;
	}

	static Result parse(final List<String> rows, final int page, final Rectangle crop, final Rectangle area, final String namedSeason) {
		final var text = new StringBuilder();
		final var words = new ArrayList<Word>();
		String line = "";
		for (final String row : rows) {
			final String[] cells = row.split("\\t", 12);
			if (cells.length != 12 || !"5".equals(cells[0]) || cells[11].isBlank()) {
				continue;
			}
			final String key = String.join("/", cells[2], cells[3], cells[4]);
			text.append(key.equals(line) ? ' ' : '\n');
			line = key;
			final int start = text.length();
			text.append(cells[11]);
			words.add(new Word(start,
					text.length(),
					new Rectangle(crop.x + Integer.parseInt(cells[6]),
							crop.y + Integer.parseInt(cells[7]),
							Integer.parseInt(cells[8]),
							Integer.parseInt(cells[9]))));
		}
		Result best = Result.EMPTY;
		final var dates = ExamOcr.DATE.matcher(text);
		while (dates.find()) {
			int year = Integer.parseInt(dates.group(4));
			if (year < 100) {
				year += year < 70 ? 2000 : 1900;
			}
			try {
				final var date = LocalDate.of(year, ExamOcr.month(dates), Integer.parseInt(dates.group(1)));
				final Box box = Box.from(page, ExamOcr.bounds(words, dates.start(), dates.end()).intersection(area), area);
				final var candidate = new Result(date.toString(), box, "", null);
				if (best.date.isEmpty() || best.season().isEmpty()) {
					best = candidate;
				}
				if (!namedSeason.isEmpty() && namedSeason.equals(candidate.season())) {
					best = candidate;
					break;
				}
			} catch (final DateTimeException ignored) {
				// Skip impossible dates and continue looking through the header.
			}
		}
		final var codes = new LinkedHashSet<String>();
		Rectangle region = null;
		final var label = ExamOcr.LABEL.matcher(text);
		final int afterLabel = label.find() ? label.end() : -1;
		final var sections = ExamOcr.SECTION.matcher(text);
		while (sections.find()) {
			final String code = sections.group(1).toUpperCase(Locale.ROOT);
			final int start = sections.start();
			final int end = sections.end();
			// Sparse OCR often reads GCC as Gcc. Accept mixed case in lists and labelled cells,
			// while avoiding ordinary words such as "ce" and "Geld" in the question text.
			final boolean labelled = afterLabel >= 0 && start >= afterLabel && text.substring(afterLabel, start).isBlank();
			final boolean list = text.substring(Math.max(0, start - 3), start).contains("/")
					|| text.substring(end, Math.min(text.length(), end + 3)).contains("/");
			if (!labelled && !list && !code.equals(sections.group(1)) && crop.width == area.width) {
				continue;
			}
			codes.add(code);
			final Rectangle r = ExamOcr.bounds(words, sections.start(), sections.end());
			region = region == null ? r : region.union(r);
		}
		return new Result(best.date,
				best.dateBox,
				String.join(",", codes),
				region == null ? null : Box.from(page, region.intersection(area), area));
	}

	static final class EngineUnavailable extends IOException {
		private static final long serialVersionUID = 7235311072662176440L;

		EngineUnavailable(final IOException cause) {
			super("Install Tesseract and add it to PATH", cause);
		}
	}

	static Result scan(final Path file, final Box selection, final String namedSeason) throws IOException, InterruptedException {
		final Box box = selection == null ? new Box(0, 0, 0, 1, .35) : selection;
		final Path input = Files.createTempFile("exam-", ".png");
		try {
			final Rectangle area;
			final Rectangle crop;
			try (var pdf = new PdfPages(file)) {
				final var size = pdf.layout().get(box.page);
				final float scale = (float) Math.min(3.5, Math.sqrt(6000000 / size.width() / size.height()));
				final var image = pdf.render(box.page, scale, ImageType.GRAY);
				area = new Rectangle(image.getWidth(), image.getHeight());
				crop = box.pixels(area);
				ImageIO.write(image.getSubimage(crop.x, crop.y, crop.width, crop.height), "png", input.toFile());
			}
			if (Thread.interrupted()) {
				throw new InterruptedException();
			}
			final Path output = Files.createTempFile("exam-", ".tsv");
			try {
				final var builder = new ProcessBuilder("tesseract",
						input.toString(),
						"stdout",
						"--psm",
						selection == null ? "11" : "6",
						"tsv");
				builder.environment().put("OMP_THREAD_LIMIT", "1");
				builder.redirectOutput(output.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD);
				final Process process;
				try {
					process = builder.start();
				} catch (final IOException ex) {
					throw new EngineUnavailable(ex);
				}
				try {
					if (!process.waitFor(45, TimeUnit.SECONDS)) {
						throw new IOException("Tesseract timed out");
					}
					if (process.exitValue() != 0) {
						throw new IOException("Tesseract failed. Check the English language data.");
					}
				} finally {
					if (process.isAlive()) {
						process.destroyForcibly();
					}
				}
				return ExamOcr.parse(Files.readAllLines(output), box.page, crop, area, namedSeason);
			} finally {
				Files.deleteIfExists(output);
			}
		} finally {
			Files.deleteIfExists(input);
		}
	}
}
