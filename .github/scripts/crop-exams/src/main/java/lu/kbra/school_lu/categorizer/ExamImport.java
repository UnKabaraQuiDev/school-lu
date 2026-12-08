package lu.kbra.school_lu.categorizer;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.time.Year;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

import lu.kbra.school_lu.ExamFiles;

import static java.nio.file.StandardCopyOption.COPY_ATTRIBUTES;

final class ExamImport {
    static final List<String> SEASONS = List.of("SUMMER", "SEPTEMBER", "ETE", "SEPT", "AJO");
    static final List<String> SUBTYPES = List.of("", "REP", "AJOU");
    static final List<String> VERSIONS = List.of("", "VD", "VF");
    static final List<String> TYPES = List.of("ENONCE", "CORRIGE", "DATA", "ORAL");
    private static final List<String> SECTIONS = List.of("CA", "CB", "CC", "CD", "CE", "CF", "CG", "CI",
            "GACV", "GCC", "GCG", "GED", "GIG", "GIN", "GSE", "GSH", "GSI", "GSN", "GSO");
    private static final Pattern NAME = Pattern.compile(
            "(.+?)_([0-9]{4})_([A-Z]+)(?:_(REP|AJOU))?(?:_(.+?))?_(DATA|CORRIGE|ENONCE|ORAL)\\.PDF",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern YEAR = Pattern.compile("(?<![0-9])(?:19|20)[0-9]{2}(?![0-9])");

    private ExamImport() {}

    record Fields(String section, String subject, String year, String season, String subtype, String name,
                  String version, String type) {
        Path relativePath() {
            String sectionCode = code(section);
            String subjectCode = code(subject);
            String optionalName = code(name);
            String seasonCode = code(season);
            String subtypeCode = code(subtype);
            String versionCode = code(version);
            String typeCode = code(type);
            String examYear = year.strip();
            if (!sectionCode.matches("[A-Z0-9]+")) {
                throw new IllegalArgumentException("Enter a section code, such as CI.");
            }
            if (!subjectCode.matches("[A-Z0-9]+(?:[_-][A-Z0-9]+)*")) {
                throw new IllegalArgumentException("Enter a subject code, such as MATH1 or 4LANG_CHINO.");
            }
            if (!examYear.matches("[0-9]{4}")) {
                throw new IllegalArgumentException("Enter a four-digit year.");
            }
            if (!seasonCode.matches("[A-Z]+")) {
                throw new IllegalArgumentException("Enter a season code, such as SUMMER.");
            }
            if (!SUBTYPES.contains(subtypeCode) || !VERSIONS.contains(versionCode) || !TYPES.contains(typeCode)) {
                throw new IllegalArgumentException("Choose a valid subtype, version, and document type.");
            }
            if (!optionalName.isEmpty() && !optionalName.matches("[\\p{L}0-9]+(?:[_-][\\p{L}0-9]+)*")) {
                throw new IllegalArgumentException("Use letters, numbers, underscores, or hyphens for the optional name.");
            }
            if (optionalName.matches("(REP|AJOU)(_.+)?|(?:.+_)?(VD|VF)")) {
                throw new IllegalArgumentException("Choose REP, AJOU, VD and VF in the subtype or version field.");
            }
            String prefix = sectionCode + "_" + subjectCode;
            String filename = String.join("_", prefix, examYear, seasonCode) + suffix(subtypeCode)
                    + suffix(optionalName) + suffix(versionCode) + "_" + typeCode + ".pdf";
            return Path.of(sectionCode, prefix, filename);
        }
    }

    private static String suffix(String value) { return value.isEmpty() ? "" : "_" + value; }
    private static String code(String value) {
        return value.strip().toUpperCase(Locale.ROOT).replaceAll("[\\s\\p{Z}]+", "_");
    }

    static Fields parse(String filename) {
        var match = NAME.matcher(filename.toUpperCase(Locale.ROOT));
        if (!match.matches()) {
            return null;
        }
        String prefix = match.group(1);
        int separator = prefix.indexOf('_');
        if (separator <= 0 || separator == prefix.length() - 1) {
            return null;
        }
        String extra = match.group(5) == null ? "" : match.group(5);
        int lastSeparator = extra.lastIndexOf('_');
        String lastToken = extra.substring(lastSeparator + 1);
        String version = !lastToken.isEmpty() && VERSIONS.contains(lastToken) ? lastToken : "";
        String name = version.isEmpty() ? extra : lastSeparator < 0 ? "" : extra.substring(0, lastSeparator);
        return new Fields(prefix.substring(0, separator), prefix.substring(separator + 1), match.group(2),
                match.group(3), match.group(4) == null ? "" : match.group(4), name, version, match.group(6));
    }

    static Fields suggest(Path source, Catalog catalog, Fields last) {
        Fields parsed = parse(source.getFileName().toString());
        if (parsed != null) {
            return parsed;
        }
        String filename = source.getFileName().toString();
        String text = Normalizer.normalize(filename, Normalizer.Form.NFD).replaceAll("\\p{M}+", "")
                .toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]+", " ");
        String words = " " + text + " ";
        String section = "";
        String year = "";
        var yearInName = YEAR.matcher(filename);
        if (yearInName.find()) {
            year = yearInName.group();
        }
        for (Path dir = source.getParent(); dir != null; dir = dir.getParent()) {
            Path leaf = dir.getFileName();
            if (leaf == null) {
                continue;
            }
            String value = code(leaf.toString());
            if (section.isEmpty() && catalog.sections.contains(value)) {
                section = value;
            }
            if (year.isEmpty() && YEAR.matcher(value).matches()) {
                year = value;
            }
        }
        if (section.isEmpty() && last != null) {
            section = last.section;
        }
        String subject = catalog.subjects(section).stream()
                .sorted(Comparator.comparingInt(String::length).reversed())
                .filter(value -> words.contains(" " + value.replace('_', ' ').replace('-', ' ') + " "))
                .findFirst().orElse("");
        if (subject.isEmpty() && last != null && section.equals(last.section)) {
            subject = last.subject;
        }
        String season;
        if (words.matches(".* (SEPT|SEPTEMBER|SEPTEMBRE|OCTOBRE|AUTOMNE) .*")) {
            season = "SEPTEMBER";
        } else if (words.matches(".* (SUMMER|ETE|JUIN|MAI) .*")) {
            season = "SUMMER";
        } else if (words.matches(".* (AJOURNEMENT|AJO) .*")) {
            season = "AJO";
        } else {
            season = last == null ? "" : last.season;
        }
        String subtype = words.matches(".* (REP|REPECHAGE) .*") ? "REP" : words.contains(" AJOU ") ? "AJOU" : "";
        String type = TYPES.stream().filter(value -> words.contains(" " + value + " ")).findFirst().orElse("ENONCE");
        return new Fields(section, subject, year.isEmpty() && last != null ? last.year : year, season, subtype, "",
                words.contains(" VF ") ? "VF" : words.contains(" VD ") ? "VD" : "", type);
    }

    static final class Catalog {
        private final Set<String> sections = new TreeSet<>(SECTIONS);
        private final Map<String, Set<String>> subjects = new TreeMap<>();
        private final Set<String> years = new TreeSet<>(Comparator.reverseOrder());
        private final Set<String> seasons = new TreeSet<>(SEASONS);
        private final Set<String> names = new TreeSet<>();

        Catalog() {
            int current = Year.now().getValue();
            IntStream.rangeClosed(current - 25, current + 1).mapToObj(Integer::toString).forEach(years::add);
        }

        void read(Path root) throws IOException {
            for (Path pdf : ExamFiles.pdfs(root)) {
                Fields fields = parse(pdf.getFileName().toString());
                if (fields != null) {
                    add(fields);
                }
            }
        }

        void add(Fields fields) {
            String section = code(fields.section);
            sections.add(section);
            subjects.computeIfAbsent(section, ignored -> new TreeSet<>()).add(code(fields.subject));
            years.add(fields.year.strip());
            seasons.add(code(fields.season));
            if (!fields.name.isBlank()) {
                names.add(code(fields.name));
            }
        }

        List<String> sections() { return List.copyOf(sections); }
        List<String> years() { return List.copyOf(years); }
        List<String> names() { return List.copyOf(names); }

        List<String> seasons() {
            var values = new ArrayList<>(SEASONS);
            seasons.stream().filter(value -> !SEASONS.contains(value)).forEach(values::add);
            return List.copyOf(values);
        }

        List<String> subjects(String section) {
            if (code(section).isEmpty()) {
                return subjects.values().stream().flatMap(Collection::stream).distinct().sorted().toList();
            }
            return List.copyOf(subjects.getOrDefault(code(section), Set.of()));
        }
    }

    enum CopyResult { COPIED, ALREADY_PRESENT }

    static CopyResult copy(Path source, Path root, Fields fields) throws IOException {
        Path relative = fields.relativePath();
        Path directory = ExamFiles.ensureDirectory(root.resolve(relative.getParent()));
        Path target = directory.resolve(relative.getFileName());
        if (Files.isRegularFile(target) && Files.isSameFile(source, target)) {
            return CopyResult.ALREADY_PRESENT;
        }
        try {
            Files.copy(source, target, COPY_ATTRIBUTES);
            return CopyResult.COPIED;
        } catch (FileAlreadyExistsException ex) {
            if (Files.isRegularFile(target) && Files.mismatch(source, target) < 0) {
                return CopyResult.ALREADY_PRESENT;
            }
            throw new IOException("A different file already exists at " + target, ex);
        }
    }

    static List<Path> sources(Path source, Path destination) throws IOException {
        Path root = source.toRealPath();
        Path target = ExamFiles.directoryLocation(destination);
        List<Path> sources = new ArrayList<>();
        for (Path pdf : ExamFiles.pdfs(root)) {
            if (root.equals(target) || !pdf.getParent().toRealPath().startsWith(target)) {
                sources.add(pdf);
            }
        }
        return List.copyOf(sources);
    }
}
