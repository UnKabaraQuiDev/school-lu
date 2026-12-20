package lu.kbra.school_lu.db.migration;

import java.sql.SQLException;
import java.sql.Statement;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import lu.kbra.pclib.db.migration.DatabaseMigration;
import lu.kbra.pclib.db.migration.MigrationPhase;
import lu.kbra.school_lu.db.table.ExamAttachmentTable;

@Component
public class EnonceToStmt implements DatabaseMigration {

	@Lazy
	@Autowired
	private ExamAttachmentTable examAttachmentTable;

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
						stmt.execute("UPDATE " + examAttachmentTable.getQualifiedName()
								+ " SET location = REPLACE(location, 'ENONCE', 'STATEMENT')");
					}

				} };
	}

}
