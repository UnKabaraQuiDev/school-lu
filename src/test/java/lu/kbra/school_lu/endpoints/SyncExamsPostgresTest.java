package lu.kbra.school_lu.endpoints;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.SpringApplication;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import lu.kbra.school_lu.SlMain;

/**
 * Uses a disposable PostgreSQL instance; creates and removes its own database. Run with
 * SCHOOL_LU_TEST_DB_PORT and mvn test -DargLine=--add-opens=java.base/java.lang=ALL-UNNAMED,
 * matching the PCLib JVM option already used by the application's Dockerfile.
 */
@EnabledIfEnvironmentVariable(named = "SCHOOL_LU_TEST_DB_PORT", matches = "[0-9]+")
class SyncExamsPostgresTest {

	private static final String INDEX = """
			Section,Subject,Year,Season,Subtype,Name,Language,Qualifier,Attachement,Source,Date
			CB,PHYSI,2019,SEPTEMBER,REP,,VFRENCH,STATEMENT,rep.pdf,,2019-09-23
			CB,PHYSI,2019,SEPTEMBER,REP,,VFRENCH,SOLUTION,solution.pdf,,
			CB,PHYSI,2019,SEPTEMBER,AJOU,,VFRENCH,STATEMENT,ajou.pdf,,
			CB,PHYSI,2019,SEPTEMBER,REP,AJOU,VFRENCH,STATEMENT,alias-ajou.pdf,CB:PHYSI:2019:SEPTEMBER:AJOU:VFRENCH:STATEMENT,
			CC,PHYSI,2019,SEPTEMBER,REP,,VFRENCH,STATEMENT,alias-rep.pdf,CB:PHYSI:2019:SEPTEMBER:REP:VFRENCH:STATEMENT,
			""";
	private static final String EXERCISES = """
			Section,Subject,Year,Season,Subtype,Name,Source,Exercise Index,Qualifier,Alternative Index,Additive box,Subtractive boxes,Attachment,Tags,SourceExam
			CB,PHYSI,2019,SEPTEMBER,REP,VFRENCH,rep.pdf,1,STATEMENT,0,"((0, 0), (10, 20))","((1, 1), (2, 2));((3, 3), (4, 4))",rep/1.webp,,
			CC,PHYSI,2019,SEPTEMBER,REP,VFRENCH,alias-rep.pdf,1,STATEMENT,0,"((0, 0), (10, 20))","((1, 1), (2, 2));((3, 3), (4, 4))",alias-rep/1.webp,,CB:PHYSI:2019:SEPTEMBER:REP:VFRENCH:STATEMENT
			""";

	private static String hashedIndex(String csv) {
		StringBuilder result = new StringBuilder();
		for (String line : csv.lines().toList()) {
			String hash = line.startsWith("Section,") ? "SHA256"
					: (line.contains("solution.pdf") ? "b"
							: line.contains("ajou.pdf") ? "c"
							: "a").repeat(64);
			result.append(line).append(',').append(hash).append('\n');
		}
		return result.toString();
	}

	private static long count(final Connection connection, final String sql) throws Exception {
		try (Statement statement = connection.createStatement(); ResultSet result = statement.executeQuery(sql)) {
			assertTrue(result.next());
			return result.getLong(1);
		}
	}

	@Test
	void repeatedImportsReuseDocumentsAndPartsEvenWhenLinkedPartNamesCollide() throws Exception {
		final String database = "sync_regression_" + UUID.randomUUID().toString().replace("-", "");
		final String port = System.getenv("SCHOOL_LU_TEST_DB_PORT");
		final String password = System.getenv().getOrDefault("SCHOOL_LU_TEST_DB_PASSWORD", "sync-test");
		final String address = "jdbc:postgresql://127.0.0.1:" + port + "/";
		try {
			try (var context = SpringApplication.run(SlMain.class,
					"--server.address=127.0.0.1",
					"--server.port=0",
					"--management.server.port=0",
					"--pclib.db.postgres-main.host=127.0.0.1",
					"--pclib.db.postgres-main.port=" + port,
					"--pclib.db.postgres-main.password=" + password,
					"--pclib.db.postgres-main.name=" + database,
					"--app.security.remember-me.sk=sync-test",
					"--app.index.sync-key=sync-test");
					Connection connection = DriverManager.getConnection(address + database, "postgres", password)) {
				final var mvc = MockMvcBuilders.standaloneSetup(context.getBean(CiIndexController.class)).build();
				long document = 0;
				long part = 0;
				for (int pass = 0; pass < 3; pass++) {
					final var pending = mvc.perform(multipart("/ci/index/exams").file(
							new MockMultipartFile("file", "index.csv", "text/csv", hashedIndex(INDEX).getBytes(StandardCharsets.UTF_8)))
							.header("X-Index-Sync-Key", "sync-test")).andReturn();
					assertFalse(pending.getAsyncResult(15000) instanceof Throwable);
					final var response = mvc.perform(asyncDispatch(pending)).andReturn().getResponse();
					assertEquals(200, response.getStatus());
					assertTrue(response.getContentAsString().contains("event:complete"));
					assertFalse(response.getContentAsString().contains("event:warning"));
					assertEquals(3, count(connection, "SELECT count(*) FROM exam_attachment"));
					assertEquals(2, count(connection, "SELECT count(*) FROM exam_part"));
					assertEquals(3, count(connection, "SELECT count(*) FROM exam"));
					assertEquals(4, count(connection, "SELECT count(*) FROM exam_part_exam"));
					if (pass == 0) {
						document = count(connection, "SELECT id FROM exam_attachment WHERE location='rep.pdf'");
						part = count(connection, "SELECT exam_part_id FROM exam_attachment WHERE location='rep.pdf'");
					} else {
						assertEquals(document, count(connection, "SELECT id FROM exam_attachment WHERE location='rep.pdf'"));
						assertEquals(part, count(connection, "SELECT exam_part_id FROM exam_attachment WHERE location='rep.pdf'"));
					}
				}
				assertEquals(1,
						count(connection, "SELECT count(*) FROM exam_attachment WHERE location='rep.pdf' AND usage_date='2019-09-23'"));
				assertEquals(1,
						count(connection,
								"SELECT count(DISTINCT exam_part_id) FROM exam_attachment WHERE location IN ('rep.pdf','solution.pdf')"));
				assertEquals(1,
						count(connection,
								"SELECT count(*) FROM pg_constraint WHERE conrelid='exam_attachment'::regclass "
										+ "AND contype='u' AND pg_get_constraintdef(oid)='UNIQUE (location)'"));
				for (int pass = 0; pass < 2; pass++) {
					final var pending = mvc.perform(multipart("/ci/index/exercises")
							.file(new MockMultipartFile("file", "index.csv", "text/csv", EXERCISES.getBytes(StandardCharsets.UTF_8)))
							.header("X-Index-Sync-Key", "sync-test")).andReturn();
					assertFalse(pending.getAsyncResult(15000) instanceof Throwable);
					final var response = mvc.perform(asyncDispatch(pending)).andReturn().getResponse();
					assertTrue(response.getContentAsString().contains("event:complete"));
					assertFalse(response.getContentAsString().contains("event:warning"));
					assertEquals(1, count(connection, "SELECT count(*) FROM exercise"));
					assertEquals(1, count(connection, "SELECT count(*) FROM exercise_attachment"));
					assertEquals(part, count(connection, "SELECT exam_part_id FROM exercise"));
					assertEquals(document, count(connection, "SELECT exam_attachment_id FROM exercise_attachment"));
					assertEquals(3, count(connection, "SELECT count(*) FROM exam_attachment"));
				}
				assertEquals(2, count(connection, "SELECT cardinality(subtractive_rectangles) FROM exercise_attachment"));
				long duplicatePart = count(connection, "INSERT INTO exam_part(name) VALUES ('VFRENCH') RETURNING id");
				try (var stmt = connection.createStatement()) {
					stmt.executeUpdate("INSERT INTO exam_part_exam(exam_part_id,exam_id) SELECT " + duplicatePart
							+ ",exam_id FROM exam_part_exam WHERE exam_part_id=" + part);
					stmt.executeUpdate("UPDATE exam_attachment SET exam_part_id=" + duplicatePart + " WHERE location='solution.pdf'");
					stmt.executeUpdate("INSERT INTO exam_attachment(exam_part_id,qualifier,location) VALUES (" + duplicatePart
							+ ",'STATEMENT','alias-rep.pdf')");
				}
				long originalExercise = count(connection, "SELECT id FROM exercise WHERE exam_part_id=" + part);
				long duplicateExercise = count(connection,
						"INSERT INTO exercise(exam_part_id,exercise_index) VALUES (" + duplicatePart + ",1) RETURNING id");
				long user = count(connection,
						"INSERT INTO \"user\"(username,email,password_hash,last_update,created_at,enabled) VALUES ('merge-test','merge@example.com','test-only',current_timestamp,current_timestamp,true) RETURNING id");
				try (var stmt = connection.createStatement()) {
					stmt.executeUpdate("INSERT INTO user_exercise(user_id,exercise_id,status,timestamp) VALUES (" + user + ","
							+ originalExercise + ",'FAILED','2026-01-01T00:00:00Z'),(" + user + "," + duplicateExercise
							+ ",'SUCCESS','2026-02-01T00:00:00Z')");
				}

				var repair = mvc.perform(multipart("/ci/index/exams")
						.file(new MockMultipartFile("file", "index.csv", "text/csv", hashedIndex(INDEX).getBytes(StandardCharsets.UTF_8)))
						.header("X-Index-Sync-Key", "sync-test")).andReturn();
				repair.getAsyncResult(15000);
				String repaired = mvc.perform(asyncDispatch(repair)).andReturn().getResponse().getContentAsString();
				assertTrue(repaired.contains("event:complete"), repaired);
				assertEquals(2, count(connection, "SELECT count(*) FROM exam_part"));
				assertEquals(1, count(connection, "SELECT count(*) FROM exercise"));
				assertEquals(1,
						count(connection, "SELECT count(*) FROM user_exercise WHERE status='SUCCESS' AND exercise_id=" + originalExercise));

				// Upgrade compatibility: the old canonical path can already be an alias before hashes are
				// backfilled.
				try (var stmt = connection.createStatement()) {
					stmt.executeUpdate("UPDATE exam_attachment SET sha256=NULL");
				}
				String promoted = INDEX.replace("rep.pdf,,2019-09-23", "rep.pdf,CC:PHYSI:2019:SEPTEMBER:REP:VFRENCH:STATEMENT,2019-09-23")
						.replace("alias-rep.pdf,CB:PHYSI:2019:SEPTEMBER:REP:VFRENCH:STATEMENT,", "alias-rep.pdf,,2019-09-23");
				for (String csv : new String[] { hashedIndex(promoted), hashedIndex(promoted).replace("2019-09-23", "not-a-date") }) {
					var pending = mvc.perform(multipart("/ci/index/exams")
							.file(new MockMultipartFile("file", "index.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8)))
							.header("X-Index-Sync-Key", "sync-test")).andReturn();
					pending.getAsyncResult(15000);
					String body = mvc.perform(asyncDispatch(pending)).andReturn().getResponse().getContentAsString();
					assertTrue(body.contains(csv.contains("not-a-date") ? "event:error" : "event:complete"), body);
					assertEquals(document, count(connection, "SELECT id FROM exam_attachment WHERE location='alias-rep.pdf'"));
					assertEquals(part, count(connection, "SELECT exam_part_id FROM exam_attachment WHERE location='alias-rep.pdf'"));
					assertEquals(3, count(connection, "SELECT count(*) FROM exam_attachment"));
					assertEquals(0, count(connection, "SELECT count(*) FROM exam_attachment WHERE location LIKE '__index_sync__/%'"));
				}
				connection.setAutoCommit(false);
				try (var lock = connection.createStatement()) {
					lock.execute("SELECT pg_advisory_xact_lock(724611285)");
					var pending = mvc.perform(multipart("/ci/index/exams").file(
							new MockMultipartFile("file", "index.csv", "text/csv", hashedIndex(promoted).getBytes(StandardCharsets.UTF_8)))
							.header("X-Index-Sync-Key", "sync-test")).andReturn();
					pending.getAsyncResult(15000);
					String body = mvc.perform(asyncDispatch(pending)).andReturn().getResponse().getContentAsString();
					assertTrue(body.contains("Another index upload is running"), body);
				} finally {
					connection.rollback();
					connection.setAutoCommit(true);
				}

			}
		} finally {
			try (Connection admin = DriverManager.getConnection(address + "postgres", "postgres", password);
					Statement statement = admin.createStatement()) {
				statement.execute("DROP DATABASE IF EXISTS " + database + " WITH (FORCE)");
			}
		}
	}
}
