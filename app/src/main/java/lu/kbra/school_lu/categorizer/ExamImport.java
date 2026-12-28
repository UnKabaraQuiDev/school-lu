package lu.kbra.school_lu.categorizer;

import static java.nio.file.StandardCopyOption.COPY_ATTRIBUTES;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.text.Normalizer;
import java.time.Year;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

import lu.kbra.school_lu.common.ExamDates;
import lu.kbra.school_lu.common.ExamFiles;
import lu.kbra.school_lu.common.ExamName;

final class ExamImport {
	static final List<String> SEASONS = List.of("SUMMER", "SEPTEMBER", "ETE", "SEPT");
	static final List<String> SUBTYPES = List.of("", "REP", "AJOU");
	private static final List<String> LANGUAGES = List.of("VGERMAN", "VFRENCH", "VENGLISH", "VNONE");
	private static final Pattern LANGUAGE = Pattern.compile(ExamName.LANGUAGE_CODES);
	static final List<String> TYPES = List.of("STATEMENT", "CORRIGE", "DATA", "ORAL");
	private static final List<String> SECTIONS = List.of("CA",
			"CB",
			"CC",
			"CD",
			"CE",
			"CF",
			"CG",
			"CI",
			"GACV",
			"GCC",
			"GCG",
			"GEA",
			"GED",
			"GIG",
			"GIN",
			"GSE",
			"GSH",
			"GSI",
			"GSN",
			"GSO");
	private static final Pattern NAME = Pattern.compile(
			"(.+?)_([0-9]{4})_([A-Z]+)(?:_(REP|AJOU))?(?:_(.+?))?_(DATA|CORRIGE|STATEMENT|ENONCE|ORAL)\\.PDF",
			Pattern.CASE_INSENSITIVE);
	private static final Pattern JANUARY = Pattern.compile(" (?:JAN|JANV|JANUARY|JANVIER|JANUAR) ");
	private static final Pattern AJOU = Pattern.compile("AJO|AJOU|AJOURNEMENT");
	private static final Pattern YEAR = Pattern.compile("(?<![0-9])(?:19|20)[0-9]{2}(?![0-9])");

	private ExamImport() {
	}

	record Fields(
			String section,
			String subject,
			String year,
			String season,
			String subtype,
			String name,
			String language,
			String type,
			String date) {
		Fields(
				final String section,
				final String subject,
				final String year,
				final String season,
				final String subtype,
				final String name,
				final String language,
				final String type) {
			this(section, subject, year, season, subtype, name, language, type, "");
		}

		Fields {
			date = date.strip();
			if ("JANUARY".equalsIgnoreCase(season)) {
				season = "SUMMER";
			}
			subject = ExamName.normalizePart(subject);
			name = ExamName.normalizePart(name);
			language = ExamImport.languageInput(language);
		}

		Fields withDate(final String value) {
			return new Fields(this.section, this.subject, this.year, this.season, this.subtype, this.name, this.language, this.type, value);
		}

		Fields normalized() {
			return new Fields(String.join(",", ExamImport.sectionCodes(this.section)),
					ExamImport.code(this.subject),
					this.year.strip(),
					ExamImport.code(this.season),
					ExamImport.code(this.subtype),
					ExamImport.code(this.name),
					ExamImport.code(this.language),
					ExamImport.code(this.type),
					this.date);
		}

		List<Path> relativePaths() {
			return ExamImport.sectionCodes(this.section).stream().map(this::relativePath).toList();
		}

		Path relativePath() {
			return this.relativePath(ExamImport.code(this.section));
		}

		private Path relativePath(final String sectionCode) {
			final String subjectCode = ExamImport.code(this.subject);
			final String optionalName = ExamImport.code(this.name);
			final String seasonCode = ExamImport.code(this.season);
			final String subtypeCode = ExamImport.code(this.subtype);
			final String languageCode = ExamImport.languageFilename(this.language);
			final String typeCode = ExamImport.code(this.type);
			final String examYear = this.year.strip();
			if (!sectionCode.matches("[A-Z0-9]+")) {
				throw new IllegalArgumentException("Enter section codes separated by commas, such as GIN,GIG.");
			}
			if (!subjectCode.matches("[A-Z0-9]+(?:-[A-Z0-9]+)*")) {
				throw new IllegalArgumentException("Enter a subject code, such as MATH1 or 4LANG-CHINO.");
			}
			if (!examYear.matches("[0-9]{4}")) {
				throw new IllegalArgumentException("Enter a four-digit year.");
			}
			if (ExamImport.AJOU.matcher(seasonCode).matches()) {
				throw new IllegalArgumentException("Choose AJOU as the subtype and enter a season, such as SUMMER.");
			}
			if (!seasonCode.matches("[A-Z]+")) {
				throw new IllegalArgumentException("Enter a season code, such as SUMMER.");
			}
			if (!ExamImport.SUBTYPES.contains(subtypeCode) || !ExamImport.TYPES.contains(typeCode)) {
				throw new IllegalArgumentException("Choose a valid subtype and document type.");
			}
			if (!optionalName.isEmpty() && !optionalName.matches("[\\p{L}0-9]+(?:-[\\p{L}0-9]+)*")) {
				throw new IllegalArgumentException("Use letters, numbers, spaces, underscores, or hyphens for the optional name.");
			}
			if (optionalName.matches("REP|AJOU|VD|VF")) {
				throw new IllegalArgumentException("Use the subtype and language fields for REP, AJOU, VD and VF.");
			}
			final String prefix = sectionCode + "_" + subjectCode;
			final String filename = String.join("_", prefix, examYear, seasonCode) + ExamImport.suffix(subtypeCode)
					+ ExamImport.suffix(optionalName) + "_" + languageCode + "_" + typeCode + ".pdf";
			if (!ExamName.date(filename).isEmpty()) {
				throw new IllegalArgumentException("Use the date field for an exam date.");
			}
			ExamDates.validate(this.date);
			return Path.of(sectionCode, prefix, filename);
		}
	}

	private static List<String> sectionCodes(final String section) {
		return Arrays.stream(section.split(",", -1)).map(ExamImport::code).distinct().toList();
	}

	private static String suffix(final String value) {
		return value.isEmpty() ? "" : "_" + value;
	}

	private static String code(final String value) {
		return value.strip().toUpperCase(Locale.ROOT).replaceAll("[\\s\\p{Z}]+", "_");
	}

	private static String languageInput(final String value) {
		return String.join(",",
				Arrays.stream(value.split("[,-]", -1)).map(String::strip).map(token -> token.toUpperCase(Locale.ROOT)).distinct().toList());
	}

	static String languageFilename(final String value) {
		final String input = ExamImport.languageInput(value);
		final String codes = input.replace(',', '-');
		if (!ExamImport.LANGUAGE.matcher(codes).matches() || input.contains(",") && List.of(input.split(",")).contains("VNONE")) {
			throw new IllegalArgumentException("Enter comma-separated languages such as VFRENCH,VGERMAN or use VNONE alone.");
		}
		return codes;
	}

	static String languageForSubject(final String subject, final String current, final String suggested) {
		return switch (ExamImport.code(subject)) {
		case "ALLEM" -> "VGERMAN";
		case "ANGLA" -> "VENGLISH";
		case "FRAN", "FRANC" -> "VFRENCH";
		default -> current.isBlank() ? suggested : current;
		};
	}

	private static String languageToken(final String token) {
		return switch (token) {
		case "VD" -> "VGERMAN";
		case "VF" -> "VFRENCH";
		case "NONE" -> "VNONE";
		default -> ExamImport.LANGUAGE.matcher(token).matches() ? token : "";
		};
	}

	static Fields parse(final String filename) {
		final String date = ExamName.date(filename);
		final String undated = date.isEmpty() ? filename : ExamName.withDate(filename, "");
		final var match = ExamImport.NAME.matcher(undated.toUpperCase(Locale.ROOT));
		if (!match.matches()) {
			return null;
		}
		final String prefix = match.group(1);
		final int separator = prefix.indexOf('_');
		if (separator <= 0 || separator == prefix.length() - 1) {
			return null;
		}
		final String extra = match.group(5) == null ? "" : match.group(5);
		final int lastSeparator = extra.lastIndexOf('_');
		final String lastToken = extra.substring(lastSeparator + 1);
		final String language = ExamImport.languageToken(lastToken);
		final String name = language.isEmpty() ? extra
				: lastSeparator < 0 ? ""
				: extra.substring(0, lastSeparator);
		final boolean legacyAjou = ExamImport.AJOU.matcher(match.group(3)).matches();
		return new Fields(prefix.substring(0, separator),
				prefix.substring(separator + 1),
				match.group(2),
				legacyAjou ? "SUMMER" : match.group(3),
				legacyAjou ? "AJOU"
						: match.group(4) == null ? ""
						: match.group(4),
				name,
				language.isEmpty() ? "VNONE" : language,
				match.group(6),
				date);
	}

	static String words(final String filename) {
		final String text = Normalizer.normalize(filename, Normalizer.Form.NFD)
				.replaceAll("\\p{M}+", "")
				.toUpperCase(Locale.ROOT)
				.replaceAll("[^A-Z0-9]+", " ");
		return " " + text + " ";
	}

	static String namedSeason(final String words) {
		if (ExamImport.JANUARY.matcher(words).find()) {
			return "SUMMER";
		}
		if (words.matches(".* (SEPT|SEPTEMBER|SEPTEMBRE|OCTOBRE|AUTOMNE) .*")) {
			return "SEPTEMBER";
		}
		if (words.matches(".* (SUMMER|ETE|JUIN|JUILLET|MAI) .*")) {
			return "SUMMER";
		}
		return "";
	}

	static String subtype(final String words) {
		if (words.matches(".* (REP|REPECHAGE) .*")) {
			return "REP";
		}
		return Arrays.stream(words.split(" ")).anyMatch(ExamImport.AJOU.asMatchPredicate()) ? "AJOU" : "";
	}

	static Fields suggest(final Path source, final Catalog catalog, final Fields last) {
		final Fields parsed = ExamImport.parse(source.getFileName().toString());
		if (parsed != null) {
			return parsed.withDate(catalog.date(source, parsed.date()));
		}
		final String filename = source.getFileName().toString();
		final String words = ExamImport.words(filename);
		String section = "";
		String year = "";
		final var yearInName = ExamImport.YEAR.matcher(filename);
		if (yearInName.find()) {
			year = yearInName.group();
		}
		for (Path dir = source.getParent(); dir != null; dir = dir.getParent()) {
			final Path leaf = dir.getFileName();
			if (leaf == null) {
				continue;
			}
			final String value = ExamImport.code(leaf.toString());
			if (section.isEmpty() && catalog.sections.contains(value)) {
				section = value;
			}
			if (year.isEmpty() && ExamImport.YEAR.matcher(value).matches()) {
				year = value;
			}
		}
		if (section.isEmpty() && last != null) {
			section = last.section;
		}
		String subject = catalog.subjects(section)
				.stream()
				.sorted(Comparator.comparingInt(String::length).reversed())
				.filter(value -> words.contains(" " + value.replace('_', ' ').replace('-', ' ') + " "))
				.findFirst()
				.orElse("");
		if (subject.isEmpty()) {
			subject = ExamImport.inferSubject(filename, words, catalog);
		}
		String season = ExamImport.namedSeason(words);
		final String subtype = ExamImport.subtype(words);
		if (season.isEmpty()) {
			season = "AJOU".equals(subtype) ? "SUMMER"
					: last == null || ExamImport.AJOU.matcher(ExamImport.code(last.season)).matches() ? ""
					: last.season;
		}
		final String type = ExamImport.TYPES.stream().filter(value -> words.contains(" " + value + " ")).findFirst().orElse("STATEMENT");
		return new Fields(section,
				subject,
				year.isEmpty() && last != null ? last.year : year,
				season,
				subtype,
				"",
				Arrays.stream(words.split(" ")).map(ExamImport::languageToken).filter(catalog.languages()::contains).findFirst().orElse(""),
				type);
	}

	private static String inferSubject(final String filename, final String words, final Catalog catalog) {
		// MEN filenames can put the subject before or after the school track and section.
		final boolean examName = ExamImport.JANUARY.matcher(words).find()
				|| words.matches(".* (ESG|ESC|EGS|ECRIT|JUIN|SEPTEMBRE|AUTOMNE) .*");
		for (final String token : filename.split("[ _().-]+")) {
			final String upper = token.toUpperCase(Locale.ROOT);
			if (token.isEmpty() || upper.matches("ESG|ESC|EGS|[0-9]{4}") || catalog.sections.contains(upper)) {
				continue;
			}
			if (catalog.subjects("").contains(upper)
					|| examName && token.matches("[A-Z]{4}[A-Z0-9]|4LANG") && !upper.matches("ECRIT|SUJET|EXAM[ES]|ORAL[ES]")) {
				return upper;
			}
			break;
		}
		return "";
	}

	record Use(Path path, Fields fields, boolean identical) {
	}

	private record Variant(String subject, String season, String subtype, String name, String language, String type) {
		Variant(final Fields fields) {
			this(fields.subject, fields.season, fields.subtype, fields.name, fields.language, fields.type);
		}
	}

	private record Indexed(Fields fields, long size) {
	}

	static final class Catalog {
		private final Map<Path, Indexed> files = new ConcurrentHashMap<>();
		private final Map<Path, ExamDates> metadata = new ConcurrentHashMap<>();
		private final Set<String> sections = new TreeSet<>(ExamImport.SECTIONS);
		private final Map<String, Set<String>> subjects = new TreeMap<>();
		private final Set<String> years = new TreeSet<>(Comparator.reverseOrder());
		private final Set<String> seasons = new TreeSet<>(ExamImport.SEASONS);
		private final Set<String> names = new TreeSet<>();
		private final Set<String> languageCombinations = new LinkedHashSet<>(ExamImport.LANGUAGES);

		Catalog() {
			final int current = Year.now().getValue();
			IntStream.rangeClosed(current - 25, current + 1).mapToObj(Integer::toString).forEach(this.years::add);
		}

		void loadDates(final Path root, final ExamDates dates) {
			this.metadata.put(root.toAbsolutePath().normalize(), dates);
		}

		String date(final Path pdf, final String fallback) {
			final Path path = pdf.toAbsolutePath().normalize();
			return this.metadata.entrySet()
					.stream()
					.filter(entry -> path.startsWith(entry.getKey()))
					.max(Comparator.comparingInt(entry -> entry.getKey().getNameCount()))
					.map(entry -> entry.getValue().date(path))
					.filter(value -> !value.isEmpty())
					.orElse(fallback);
		}

		void read(final Path root) throws IOException {
			this.loadDates(root, ExamDates.read(root));
			for (final Path pdf : ExamFiles.pdfs(root)) {
				final Fields fields = ExamImport.parse(pdf.getFileName().toString());
				if (fields != null) {
					this.add(fields);
					this.index(pdf);
				}
			}
		}

		void index(final Path pdf) throws IOException {
			final Fields fields = ExamImport.parse(pdf.getFileName().toString());
			if (fields != null) {
				this.files.put(pdf, new Indexed(fields.withDate(this.date(pdf, fields.date())), Files.size(pdf)));
			}
		}

		Map<Path, List<Path>> existingCopies(final Path destination, final List<Path> sources) throws IOException {
			final Map<Long, List<Path>> bySize = new HashMap<>();
			this.files.forEach((path, indexed) -> {
				if (path.startsWith(destination)) {
					bySize.computeIfAbsent(indexed.size, ignored -> new ArrayList<>()).add(path);
				}
			});
			final Map<Path, List<Path>> matches = new HashMap<>();
			for (final Path source : sources) {
				for (final Path candidate : bySize.getOrDefault(Files.size(source), List.of())) {
					if (!source.equals(candidate) && Files.mismatch(source, candidate) == -1) {
						matches.computeIfAbsent(source, ignored -> new ArrayList<>()).add(candidate);
					}
				}
			}
			return matches;
		}

		List<Use> uses(final Path source, final Fields selection) throws IOException {
			final long size = Files.size(source);
			final var variants = new HashSet<Variant>();
			final var identical = new HashSet<Path>();
			if (selection != null && !selection.subject.isBlank()) {
				variants.add(new Variant(selection.normalized()));
			}
			for (final var entry : this.files.entrySet()) {
				if (Thread.currentThread().isInterrupted()) {
					return List.of();
				}
				final Path path = entry.getKey();
				final Indexed candidate = entry.getValue();
				if (candidate.size == size && Files.isRegularFile(path) && Files.mismatch(source, path) == -1) {
					identical.add(path);
					variants.add(new Variant(candidate.fields));
				}
			}
			final var uses = new ArrayList<Use>();
			this.files.forEach((path, candidate) -> {
				if (variants.contains(new Variant(candidate.fields)) && Files.isRegularFile(path)) {
					uses.add(new Use(path, candidate.fields, identical.contains(path)));
				}
			});
			return uses;
		}

		void renamed(final Path source, final Path target) {
			final Indexed old = this.files.remove(source);
			final Fields fields = ExamImport.parse(target.getFileName().toString());
			if (old != null && fields != null) {
				this.files.put(target, new Indexed(fields.withDate(this.date(target, fields.date())), old.size));
				this.add(fields);
			}
		}

		void delete(final Path source, final Path target) throws IOException {
			if (!this.files.containsKey(target) || !Files.isRegularFile(target) || target.toRealPath().equals(source.toRealPath())) {
				throw new IOException("Cannot delete the source or an unlisted PDF.");
			}
			Files.delete(target);
			this.files.remove(target);
			for (final var entry : this.metadata.entrySet()) {
				if (target.toAbsolutePath().normalize().startsWith(entry.getKey())) {
					entry.getValue().set(target, "");
				}
			}
		}

		void add(final Fields fields) {
			for (final String section : ExamImport.sectionCodes(fields.section)) {
				this.sections.add(section);
				this.subjects.computeIfAbsent(section, ignored -> new TreeSet<>()).add(ExamImport.code(fields.subject));
			}
			this.years.add(fields.year.strip());
			final String season = ExamImport.code(fields.season);
			if (!ExamImport.AJOU.matcher(season).matches()) {
				this.seasons.add(season);
			}
			if (!fields.language.isBlank()) {
				this.languageCombinations.add(fields.language);
			}
			if (!fields.name.isBlank()) {
				this.names.add(ExamImport.code(fields.name));
			}
		}

		List<String> sections() {
			return List.copyOf(this.sections);
		}

		List<String> years() {
			return List.copyOf(this.years);
		}

		List<String> languages() {
			return this.languageCombinations.stream().flatMap(value -> Arrays.stream(value.split(","))).distinct().toList();
		}

		List<String> languageCombinations() {
			return List.copyOf(this.languageCombinations);
		}

		List<String> names() {
			return List.copyOf(this.names);
		}

		List<String> seasons() {
			final var values = new ArrayList<>(ExamImport.SEASONS);
			this.seasons.stream().filter(value -> !ExamImport.SEASONS.contains(value)).forEach(values::add);
			return List.copyOf(values);
		}

		List<String> subjects(final String section) {
			if (ExamImport.code(section).isEmpty()) {
				return this.subjects.values().stream().flatMap(Collection::stream).distinct().sorted().toList();
			}
			return ExamImport.sectionCodes(section)
					.stream()
					.flatMap(value -> this.subjects.getOrDefault(value, Set.of()).stream())
					.distinct()
					.sorted()
					.toList();
		}
	}

	enum CopyResult {
		COPIED,
		ALREADY_PRESENT
	}

	static CopyResult copy(final Path source, final Path root, final Fields fields) throws IOException {
		return ExamImport.copy(source, root, fields, false);
	}

	static CopyResult copy(final Path source, final Path root, final Fields fields, final boolean force) throws IOException {
		final var pending = new ArrayList<Path>();
		// Check every destination before writing the first copy.
		for (final Path relative : fields.relativePaths()) {
			final Path target = root.resolve(relative);
			if (Files.exists(target, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
				if (Files.isRegularFile(target) && Files.mismatch(source, target) == -1) {
					continue;
				}
				if (!force || !Files.isRegularFile(target)) {
					throw new IOException("A different file already exists at " + target);
				}
			}
			pending.add(target);
		}
		CopyResult result = CopyResult.ALREADY_PRESENT;
		for (final Path target : pending) {
			ExamFiles.ensureDirectory(target.getParent());
			try {
				if (force) {
					// Stage the replacement beside the target so a failed copy leaves the original intact.
					final Path staged = Files.createTempFile(target.getParent(), ".exam-", ".tmp");
					try {
						Files.copy(source, staged, COPY_ATTRIBUTES, StandardCopyOption.REPLACE_EXISTING);
						Files.move(staged, target, StandardCopyOption.REPLACE_EXISTING);
					} finally {
						Files.deleteIfExists(staged);
					}
				} else {
					Files.copy(source, target, COPY_ATTRIBUTES);
				}
				result = CopyResult.COPIED;
			} catch (final FileAlreadyExistsException ex) {
				ExamImport.checkExisting(source, target);
			}
		}
		if (!fields.date().isEmpty()) {
			final Map<Path, String> changes = new LinkedHashMap<>();
			for (final Path relative : fields.relativePaths()) {
				changes.put(root.resolve(relative), fields.date());
			}
			ExamDates.read(root).setAll(changes);
		}
		return result;
	}

	private static void checkExisting(final Path source, final Path target) throws IOException {
		if (!Files.isRegularFile(target) || Files.mismatch(source, target) != -1) {
			throw new IOException("A different file already exists at " + target);
		}
	}

	static List<Path> sources(final Path source, final Path destination) throws IOException {
		final Path root = source.toRealPath();
		final Path target = ExamFiles.directoryLocation(destination);
		final List<Path> sources = new ArrayList<>();
		for (final Path pdf : ExamFiles.pdfs(root)) {
			if (root.equals(target) || !pdf.getParent().toRealPath().startsWith(target)) {
				sources.add(pdf);
			}
		}
		return List.copyOf(sources);
	}
}
