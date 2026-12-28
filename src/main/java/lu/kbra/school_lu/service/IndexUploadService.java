package lu.kbra.school_lu.service;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import org.apache.commons.csv.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import lu.kbra.school_lu.data.ExamSeason;
import lu.kbra.school_lu.db.table.ExamTable;

import lombok.extern.slf4j.Slf4j;

/** Each upload owns exactly one connection, transaction and database-wide import lock. */
@Service
@Slf4j
public class IndexUploadService {
	private final ExamTable exams;
	private final Executor executor;
	private final ScheduledExecutorService heartbeats = Executors.newSingleThreadScheduledExecutor(r -> {
		Thread t = new Thread(r, "index-upload-heartbeat");
		t.setDaemon(true);
		return t;
	});

	public IndexUploadService(ExamTable exams, @Qualifier("applicationTaskExecutor") Executor executor) {
		this.exams = exams;
		this.executor = executor;
	}

	@jakarta.annotation.PreDestroy
	void close() {
		heartbeats.shutdownNow();
	}

	public SseEmitter upload(MultipartFile file, boolean exercises, boolean... permissions) {
		SseEmitter emitter = new SseEmitter(600_000L) {
			@Override
			protected void extendResponse(org.springframework.http.server.ServerHttpResponse response) {
				super.extendResponse(response);
				response.getHeaders().set("X-Accel-Buffering", "no");
				response.getHeaders().set("Cache-Control", "no-cache, no-transform");
			}
		};
		final byte[] bytes;
		try {
			bytes = file.getBytes();
			emitter.send(SseEmitter.event().name("status").data("Upload queued"));
		} catch (IOException error) {
			throw new IllegalArgumentException("Cannot read uploaded index", error);
		}
		if (bytes.length == 0)
			throw new IllegalArgumentException("Empty index");
		AtomicBoolean cancelled = new AtomicBoolean();
		emitter.onTimeout(() -> cancelled.set(true));
		emitter.onError(error -> cancelled.set(true));
		executor.execute(() -> {
			var pulse = heartbeats.scheduleAtFixedRate(() -> {
				try {
					emitter.send(SseEmitter.event().name("heartbeat").data("Import running"));
				} catch (Exception error) {
					cancelled.set(true);
				}
			}, 5, 5, TimeUnit.SECONDS);
			try {
				Consumer<String> progress = message -> {
					if (cancelled.get())
						throw new IllegalStateException("Upload disconnected or timed out");
					try {
						emitter.send(SseEmitter.event().name(message.matches("[0-9]+/[0-9]+") ? "progress" : "status").data(message));
					} catch (IOException error) {
						throw new UncheckedIOException(error);
					}
				};
				progress.accept("Reading and validating index");
				try (var parser = CSVFormat.DEFAULT.builder()
						.setHeader()
						.setSkipHeaderRecord(true)
						.get()
						.parse(new InputStreamReader(new ByteArrayInputStream(bytes), StandardCharsets.UTF_8))) {
					List<CSVRecord> rows = parser.getRecords();
					if (rows.isEmpty())
						throw new IllegalArgumentException("Index has no data rows");
					requireHeaders(parser.getHeaderNames(), exercises);
					try (var connection = exams.getDatabase().use()) {
						connection.setAutoCommit(false);
						try {
							execute(connection, "SET LOCAL lock_timeout='5s'");
							execute(connection, "SET LOCAL statement_timeout='60s'");
							if (number(connection, "SELECT pg_try_advisory_xact_lock(724611285)") == 0)
								throw new IllegalStateException("Another index upload is running; retry after it completes");
							progress.accept("Import lock acquired; " + rows.size() + " rows");
							Session session = new Session(connection, progress, permissions, cancelled::get);
							if (exercises)
								session.exercises(rows);
							else
								session.documents(rows);
							progress.accept("Committing " + rows.size() + " rows");
							connection.commit();
						} catch (Exception error) {
							connection.rollback();
							throw error;
						} finally {
							connection.setAutoCommit(true);
						}
					}
				}
				emitter.send(SseEmitter.event().name("complete").data("Index committed successfully"));
				emitter.complete();
			} catch (Exception error) {
				log.error("Index upload failed", error);
				try {
					emitter.send(SseEmitter.event().name("error").data("Import rolled back: " + error.getMessage()));
				} catch (Exception ignored) {
				}
				emitter.complete();
			} finally {
				pulse.cancel(false);
			}
		});
		return emitter;
	}

	static void requireHeaders(List<String> actual, boolean exercise) {
		Set<String> required = exercise
				? Set.of("Section",
						"Subject",
						"Year",
						"Season",
						"Subtype",
						"Name",
						"Qualifier",
						"Source",
						"SourceExam",
						"Exercise Index",
						"Alternative Index",
						"Attachment",
						"Additive box",
						"Subtractive boxes",
						"Tags")
				: Set.of("Section", "Subject", "Year", "Season", "Subtype", "Name", "Qualifier", "Attachement", "Source", "SHA256");
		if (!actual.containsAll(required)) {
			Set<String> missing = new TreeSet<>(required);
			missing.removeAll(actual);
			throw new IllegalArgumentException("Missing headers " + missing + "; regenerate the index with the updated client");
		}
	}

	static String part(CSVRecord r) {
		String name = r.get("Name").strip();
		if (r.isMapped("Language"))
			name = (name.isEmpty() ? "" : name + "_") + r.get("Language").strip();
		return name;
	}

	static String key(CSVRecord r) {
		lu.kbra.school_lu.data.ExamType.valueOf(r.get("Subtype"));
		lu.kbra.school_lu.data.ExamAttachmentType.valueOf(r.get("Qualifier"));
		if (Integer.parseInt(r.get("Year")) <= 0)
			throw new IllegalArgumentException("Invalid year");
		return String.join(":",
				r.get("Section").toUpperCase(Locale.ROOT),
				r.get("Subject").toUpperCase(Locale.ROOT),
				r.get("Year"),
				Objects.requireNonNull(ExamSeason.fromCsv(r.get("Season")), "Invalid season").name(),
				r.get("Subtype"),
				part(r),
				r.get("Qualifier"));
	}

	private static void bind(PreparedStatement p, Object... args) throws SQLException {
		p.setQueryTimeout(60);
		for (int i = 0; i < args.length; i++)
			p.setObject(i + 1, args[i]);
	}

	static void execute(Connection c, String sql, Object... args) throws SQLException {
		try (var p = c.prepareStatement(sql)) {
			bind(p, args);
			p.executeUpdate();
		}
	}

	static long number(Connection c, String sql, Object... args) throws SQLException {
		try (var p = c.prepareStatement(sql)) {
			bind(p, args);
			try (var r = p.executeQuery()) {
				if (!r.next())
					return 0;
				Object value = r.getObject(1);
				if (value instanceof Boolean b)
					return b ? 1 : 0;
				return value == null ? 0 : ((Number) value).longValue();
			}
		}
	}

	private static final class Session {
		final Connection c;
		final Consumer<String> progress;
		final boolean[] permissions;
		final Map<String, Long> cache = new HashMap<>();
		final long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(8);

		Session(Connection c, Consumer<String> progress, boolean[] permissions, java.util.function.BooleanSupplier cancelled) {
			this.c = c;
			this.progress = progress;
			this.permissions = permissions;
			this.cancelled = cancelled;
		}

		final java.util.function.BooleanSupplier cancelled;

		void check() {
			if (cancelled.getAsBoolean())
				throw new IllegalStateException("Upload disconnected or timed out");
			if (System.nanoTime() > deadline)
				throw new IllegalStateException("Import exceeded eight-minute limit");
		}

		long number(Connection connection, String sql, Object... args) throws SQLException {
			check();
			return IndexUploadService.number(connection, sql, args);
		}

		void execute(Connection connection, String sql, Object... args) throws SQLException {
			check();
			IndexUploadService.execute(connection, sql, args);
		}

		void tick(int i, int total) {
			if (System.nanoTime() > deadline)
				throw new IllegalStateException("Import exceeded eight-minute limit");
			if (i % 25 == 0 || i == total)
				progress.accept(i + "/" + total);
		}

		long exam(CSVRecord r) throws SQLException {
			String section = r.get("Section").toUpperCase(Locale.ROOT), subject = r.get("Subject").toUpperCase(Locale.ROOT);
			long s = id("section:" + section,
					"SELECT id FROM section WHERE name=?",
					"INSERT INTO section(name) VALUES (?) RETURNING id",
					permissions[0],
					section);
			long u = id("subject:" + s + ":" + subject,
					"SELECT id FROM subject WHERE section_id=? AND name=?",
					"INSERT INTO subject(section_id,name) VALUES (?,?) RETURNING id",
					permissions[1],
					s,
					subject);
			String season = Objects.requireNonNull(ExamSeason.fromCsv(r.get("Season")), "Invalid season").name();
			return id("exam:" + u + ":" + r.get("Year") + ":" + season + ":" + r.get("Subtype"),
					"SELECT id FROM exam WHERE subject_id=? AND year=? AND season=? AND subtype=?",
					"INSERT INTO exam(subject_id,year,season,subtype) VALUES (?,?,?,?) RETURNING id",
					permissions.length < 3 || permissions[2],
					u,
					Integer.parseInt(r.get("Year")),
					season,
					r.get("Subtype"));
		}

		long id(String key, String select, String insert, boolean create, Object... args) throws SQLException {
			Long known = cache.get(key);
			if (known != null)
				return known;
			long value = number(c, select, args);
			if (value == 0) {
				if (!create)
					throw new IllegalArgumentException("Creation disabled: " + key);
				value = number(c, insert, args);
			}
			cache.put(key, value);
			return value;
		}

		void reference(String ref, long doc) throws SQLException {
			execute(c,
					"INSERT INTO exam_attachment_reference(reference,exam_attachment_id) VALUES (?,?) ON CONFLICT(reference) DO UPDATE SET exam_attachment_id=EXCLUDED.exam_attachment_id",
					ref,
					doc);
		}

		long document(String location) throws SQLException {
			long doc = number(c, "SELECT exam_attachment_id FROM exam_attachment_reference WHERE reference=?", "location:" + location);
			return doc != 0 ? doc : number(c, "SELECT id FROM exam_attachment WHERE location=?", location);
		}

		void documents(List<CSVRecord> rows) throws SQLException {
			Map<String, CSVRecord> byKey = new HashMap<>();
			Map<String, CSVRecord> roots = new HashMap<>();
			for (var r : rows) {
				String hash = r.get("SHA256").strip().toLowerCase(Locale.ROOT);
				if (!hash.matches("[0-9a-f]{64}"))
					throw new IllegalArgumentException("Invalid SHA256 at row " + r.getRecordNumber());
				if (byKey.put(key(r), r) != null)
					throw new IllegalArgumentException("Duplicate document reference " + key(r));
				if (r.get("Source").isBlank()) {
					if (roots.put(hash, r) != null)
						throw new IllegalArgumentException("Multiple source rows for SHA256 " + hash);
				}
			}
			for (var r : rows) {
				var root = roots.get(r.get("SHA256").strip().toLowerCase(Locale.ROOT));
				if (root == null)
					throw new IllegalArgumentException("No source row for " + r.get("Attachement"));
				if (!r.get("Source").isBlank()) {
					CSVRecord target = byKey.get(r.get("Source"));
					Set<String> seen = new HashSet<>();
					while (target != null && !target.get("Source").isBlank()) {
						if (!seen.add(key(target)))
							throw new IllegalArgumentException("Source cycle");
						target = byKey.get(target.get("Source"));
					}
					if (target == null || !target.get("SHA256").equalsIgnoreCase(r.get("SHA256")))
						throw new IllegalArgumentException("Source/hash mismatch for " + key(r));
				}
			}
			// Resolve all identities before changing paths, including canonical-source promotions and swaps.
			Map<String, Long> docs = new HashMap<>();
			Map<String, Long> parts = new HashMap<>();
			Map<String, List<String>> pathsByHash = new HashMap<>();
			for (var row : rows)
				pathsByHash.computeIfAbsent(row.get("SHA256").strip().toLowerCase(Locale.ROOT), ignored -> new ArrayList<>())
						.add(row.get("Attachement"));
			for (var entry : roots.entrySet()) {
				var r = entry.getValue();
				long doc = number(c, "SELECT id FROM exam_attachment WHERE sha256=?", entry.getKey());
				if (doc == 0) {
					for (String location : pathsByHash.get(entry.getKey())) {
						long candidate = number(c, "SELECT id FROM exam_attachment WHERE location=?", location);
						if (candidate != 0 && (doc == 0 || candidate < doc))
							doc = candidate;
					}
				}
				if (doc != 0) {
					docs.put(entry.getKey(), doc);
					parts.merge(key(r).substring(0, key(r).lastIndexOf(':')),
							number(c, "SELECT exam_part_id FROM exam_attachment WHERE id=?", doc),
							Math::min);
				}
			}
			Map<Long, Long> duplicateParts = new HashMap<>();
			for (var row : rows) {
				Long winner = docs.get(row.get("SHA256").strip().toLowerCase(Locale.ROOT));
				long duplicate = number(c, "SELECT id FROM exam_attachment WHERE location=?", row.get("Attachement"));
				if (winner == null || duplicate == 0 || duplicate == winner || docs.containsValue(duplicate))
					continue;
				long oldPart = number(c, "SELECT exam_part_id FROM exam_attachment WHERE id=?", duplicate);
				long owner = number(c, "SELECT exam_part_id FROM exam_attachment WHERE id=?", winner);
				if (oldPart != owner) {
					Long previous = duplicateParts.putIfAbsent(oldPart, winner);
					if (previous != null && number(c, "SELECT exam_part_id FROM exam_attachment WHERE id=?", previous) != owner)
						throw new IllegalStateException("Legacy part spans conflicting sources: " + oldPart);
				}
				execute(c, "UPDATE exercise_attachment SET exam_attachment_id=? WHERE exam_attachment_id=?", winner, duplicate);
				execute(c, "UPDATE exam_attachment_reference SET exam_attachment_id=? WHERE exam_attachment_id=?", winner, duplicate);
				execute(c, "DELETE FROM exam_attachment WHERE id=?", duplicate);
			}
			for (var duplicate : duplicateParts.entrySet()) {
				long old = duplicate.getKey(),
						owner = number(c, "SELECT exam_part_id FROM exam_attachment WHERE id=?", duplicate.getValue());
				if (old != owner) {
					mergePart(old, owner);
					parts.replaceAll((k, v) -> v == old ? owner : v);
				}
			}

			for (long doc : new HashSet<>(docs.values()))
				execute(c, "UPDATE exam_attachment SET location=? WHERE id=?", "__index_sync__/" + doc, doc);
			int i = 0;
			for (var entry : roots.entrySet()) {
				var r = entry.getValue();
				String group = key(r).substring(0, key(r).lastIndexOf(':'));
				Long part = parts.get(group);
				if (part == null) {
					part = number(c, "INSERT INTO exam_part(name) VALUES (?) RETURNING id", part(r));
					parts.put(group, part);
				}
				Long doc = docs.get(entry.getKey());
				if (doc == null) {
					// A changed file in an existing part retains its attachment ID and exercise references.
					doc = number(c, "SELECT id FROM exam_attachment WHERE exam_part_id=? AND qualifier=?", part, r.get("Qualifier"));
					if (doc == 0)
						doc = number(c,
								"INSERT INTO exam_attachment(exam_part_id,qualifier,location,sha256) VALUES (?,?,?,?) RETURNING id",
								part,
								r.get("Qualifier"),
								r.get("Attachement"),
								entry.getKey());
				}
				long owner = number(c, "SELECT exam_part_id FROM exam_attachment WHERE id=?", doc);
				if (owner != part) {
					mergePart(owner, part);
					long previous = owner, canonical = part;
					parts.replaceAll((k, v) -> v == previous ? canonical : v);
				}
				execute(c,
						"UPDATE exam_attachment SET location=?,sha256=?,language=?,usage_date=? WHERE id=?",
						r.get("Attachement"),
						entry.getKey(),
						r.isMapped("Language") ? r.get("Language") : null,
						r.isMapped("Date") && !r.get("Date").isBlank() ? java.time.LocalDate.parse(r.get("Date")) : null,
						doc);
				docs.put(entry.getKey(), doc);
				tick(++i, roots.size());
			}
			Set<Long> affected = new HashSet<>();
			Map<Long, Set<Long>> links = new HashMap<>();
			i = 0;
			for (var r : rows) {
				long e = exam(r), doc = docs.get(r.get("SHA256").strip().toLowerCase(Locale.ROOT));
				long p = number(c, "SELECT exam_part_id FROM exam_attachment WHERE id=?", doc);
				affected.add(e);
				links.computeIfAbsent(e, k -> new HashSet<>()).add(p);
				reference("location:" + r.get("Attachement"), doc);
				reference("key:" + key(r), doc);
				tick(++i, rows.size());
			}
			for (long e : affected) {
				execute(c, "DELETE FROM exam_part_exam WHERE exam_id=?", e);
				for (long p : links.get(e))
					execute(c, "INSERT INTO exam_part_exam(exam_part_id,exam_id) VALUES (?,?)", p, e);
			}
		}

		void mergePart(long oldPart, long canonical) throws SQLException {
			// Merge only compatible copies: two different PDFs in one qualifier require explicit correction.
			if (number(c,
					"SELECT count(*) FROM exam_attachment a JOIN exam_attachment b ON a.qualifier=b.qualifier WHERE a.exam_part_id=? AND b.exam_part_id=?",
					oldPart,
					canonical) != 0)
				throw new IllegalStateException("Conflicting PDFs on duplicate parts " + oldPart + " and " + canonical);
			List<Long> exercises = new ArrayList<>();
			try (var p = c.prepareStatement("SELECT id FROM exercise WHERE exam_part_id=? ORDER BY id")) {
				bind(p, oldPart);
				try (var rs = p.executeQuery()) {
					while (rs.next())
						exercises.add(rs.getLong(1));
				}
			}
			for (long old : exercises) {
				long target = number(c,
						"SELECT a.id FROM exercise a JOIN exercise b ON a.exercise_index=b.exercise_index WHERE a.exam_part_id=? AND b.id=?",
						canonical,
						old);
				if (target == 0) {
					execute(c, "UPDATE exercise SET exam_part_id=? WHERE id=?", canonical, old);
					continue;
				}
				execute(c,
						"INSERT INTO exercise_tag(exercise_id,tag_id) SELECT ?,tag_id FROM exercise_tag WHERE exercise_id=? ON CONFLICT DO NOTHING",
						target,
						old);
				execute(c,
						"INSERT INTO user_exercise(user_id,exercise_id,timestamp,status) SELECT user_id,?,timestamp,status FROM user_exercise WHERE exercise_id=? ON CONFLICT(user_id,exercise_id) DO UPDATE SET timestamp=EXCLUDED.timestamp,status=EXCLUDED.status WHERE user_exercise.timestamp < EXCLUDED.timestamp",
						target,
						old);
				execute(c,
						"UPDATE exercise_attachment a SET texts=COALESCE(a.texts,b.texts) FROM exercise_attachment b WHERE a.exercise_id=? AND b.exercise_id=? AND a.qualifier=b.qualifier AND a.alternative_index=b.alternative_index",
						target,
						old);
				execute(c,
						"DELETE FROM exercise_attachment a USING exercise_attachment b WHERE a.exercise_id=? AND b.exercise_id=? AND a.qualifier=b.qualifier AND a.alternative_index=b.alternative_index",
						old,
						target);
				execute(c, "UPDATE exercise_attachment SET exercise_id=? WHERE exercise_id=?", target, old);
				execute(c, "DELETE FROM exercise WHERE id=?", old);
			}
			execute(c, "UPDATE exam_attachment SET exam_part_id=? WHERE exam_part_id=?", canonical, oldPart);
			execute(c,
					"INSERT INTO exam_part_exam(exam_part_id,exam_id) SELECT ?,exam_id FROM exam_part_exam WHERE exam_part_id=? ON CONFLICT DO NOTHING",
					canonical,
					oldPart);
			execute(c, "DELETE FROM exam_part_exam WHERE exam_part_id=?", oldPart);
			execute(c, "DELETE FROM exam_part WHERE id=?", oldPart);
		}

		void exercises(List<CSVRecord> rows) throws SQLException {
			rows.sort(Comparator.comparing(r -> !r.get("SourceExam").isBlank()));
			Map<Long, Set<Long>> desiredTags = new HashMap<>();
			int i = 0;
			for (var r : rows) {
				key(r); // Validate enums and year before bypassing ORM hooks.
				long doc = document(r.get("Source"));
				if (doc == 0 && !r.get("SourceExam").isBlank())
					doc = number(c,
							"SELECT exam_attachment_id FROM exam_attachment_reference WHERE reference=?",
							"key:" + r.get("SourceExam"));
				if (doc == 0)
					throw new IllegalArgumentException("Source PDF not imported: " + r.get("Source") + "; upload exam index first");
				long part = number(c, "SELECT exam_part_id FROM exam_attachment WHERE id=?", doc), e = exam(r);
				execute(c, "INSERT INTO exam_part_exam(exam_part_id,exam_id) VALUES (?,?) ON CONFLICT DO NOTHING", part, e);
				long exercise = id("exercise:" + part + ":" + r.get("Exercise Index"),
						"SELECT id FROM exercise WHERE exam_part_id=? AND exercise_index=?",
						"INSERT INTO exercise(exam_part_id,exercise_index) VALUES (?,?) RETURNING id",
						true,
						part,
						Integer.parseInt(r.get("Exercise Index")));
				int alt = Integer.parseInt(r.get("Alternative Index"));
				if (alt < 0)
					throw new IllegalArgumentException("Negative alternative index");
				long crop = number(c,
						"SELECT id FROM exercise_attachment WHERE exercise_id=? AND qualifier=? AND alternative_index=?",
						exercise,
						r.get("Qualifier"),
						alt);
				// The first row supplies the canonical crop. Alias rows do not replace it with a symlink.
				if (crop == 0)
					execute(c,
							"INSERT INTO exercise_attachment(exercise_id,qualifier,alternative_index,location,exam_attachment_id,additive_rectangle,subtractive_rectangles) VALUES (?,?,?,?,?,?::box,?::box[])",
							exercise,
							r.get("Qualifier"),
							alt,
							r.get("Attachment"),
							doc,
							box(r.get("Additive box")),
							boxes(r.get("Subtractive boxes")));
				else {
					if (r.get("SourceExam").isBlank())
						execute(c, "UPDATE exercise_attachment SET location=? WHERE id=?", r.get("Attachment"), crop);
					execute(c,
							"UPDATE exercise_attachment SET exam_attachment_id=?,additive_rectangle=?::box,subtractive_rectangles=?::box[] WHERE id=?",
							doc,
							box(r.get("Additive box")),
							boxes(r.get("Subtractive boxes")),
							crop);
				}
				desiredTags.computeIfAbsent(exercise, ignored -> new HashSet<>());
				for (String tag : r.get("Tags").strip().toLowerCase(Locale.ROOT).split(" +"))
					if (!tag.isBlank()) {
						long t = id("tag:" + tag,
								"SELECT id FROM tag WHERE name=?",
								"INSERT INTO tag(name,color) VALUES (?,0) RETURNING id",
								permissions[4],
								tag);
						desiredTags.get(exercise).add(t);
					}
				tick(++i, rows.size());
			}
			for (var entry : desiredTags.entrySet()) {
				execute(c, "DELETE FROM exercise_tag WHERE exercise_id=?", entry.getKey());
				for (long tag : entry.getValue())
					execute(c, "INSERT INTO exercise_tag(exercise_id,tag_id) VALUES (?,?)", entry.getKey(), tag);
			}

		}

		static String box(String value) {
			if (value.isBlank())
				return null;
			String compact = value.replaceAll("\\s+", "");
			if (!compact.matches("\\(\\([-+0-9.eE]+,[-+0-9.eE]+\\),\\([-+0-9.eE]+,[-+0-9.eE]+\\)\\)"))
				throw new IllegalArgumentException("Invalid crop box: " + value);
			return compact;
		}

		java.sql.Array boxes(String value) throws SQLException {
			if (value.isBlank())
				return null;
			return c.createArrayOf("box", Arrays.stream(value.split(";")).map(Session::box).toArray(String[]::new));
		}
	}
}
