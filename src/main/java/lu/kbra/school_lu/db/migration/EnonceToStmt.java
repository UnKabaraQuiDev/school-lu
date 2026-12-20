package lu.kbra.school_lu.db.migration;

import java.sql.SQLException;
import java.sql.Statement;

import org.springframework.stereotype.Component;

import lu.kbra.pclib.db.migration.DatabaseMigration;
import lu.kbra.pclib.db.migration.MigrationPhase;

@Component
public class EnonceToStmt implements DatabaseMigration {

	@Override
	public String id() {
		return "enonce2statement";
	}

	@Override
	public String name() {
		return "Renamed location ENONCE -> STATEMENT";
	}

	@Override
	public int order() {
		return 0;
	}

	@Override
	public DatabaseMigrationPhase[] phases() {
		return new DatabaseMigrationPhase[] {
				new ManualMigrationPhase("enonce2statement", "ENONCE -> STATEMENT", 0, MigrationPhase.MANUAL) {

					@Override
					public void up(Statement stmt) throws SQLException {
						stmt.execute("UPDATE exam_attachment SET location = REPLACE(location, 'ENONCE', 'STATEMENT')");
					}

				} };
	}

}
