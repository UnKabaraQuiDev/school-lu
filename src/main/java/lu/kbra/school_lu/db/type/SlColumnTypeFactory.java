package lu.kbra.school_lu.db.type;

import java.awt.geom.Rectangle2D;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.ObjectMapper;

import lu.kbra.pclib.PCUtils;
import lu.kbra.pclib.db.dbms.PostgreSQLDbmsProvider;
import lu.kbra.pclib.db.domain.column.meta.DefaultTypeHints;
import lu.kbra.pclib.db.type.factory.DatabaseColumnTypeFactory;
import lu.kbra.pclib.db.utils.DelegatingHintOwner;
import lu.kbra.pclib.db.utils.registry.ColumnTypeFactory;
import lu.kbra.pclib.db.utils.registry.ColumnTypeRegistry;

import lombok.AllArgsConstructor;

@Component
@AllArgsConstructor
public class SlColumnTypeFactory implements DatabaseColumnTypeFactory {

	private final ObjectMapper objectMapper;

	@Override
	public void registerColumnTypes(final List<ColumnTypeFactory<?>> typeMap) {
		ColumnTypeRegistry.registerType(Rectangle2DFloatColumnType.class,
				(clazz, hints, etp) -> clazz == Rectangle2D.Float.class ? ColumnTypeRegistry.TYPE_CATCH_ALL_SCORE
						: ColumnTypeRegistry.EXCLUDE,
				(type, hints, etp) -> new Rectangle2DFloatColumnType(etp),
				typeMap);

		ColumnTypeRegistry.registerType(Rectangle2DFloatArrayColumnType.class,
				(clazz, map, etp) -> clazz.isArray() && PCUtils.getComponentType(clazz) == Rectangle2D.Float.class
						? ColumnTypeRegistry.TYPE_CATCH_ALL_SCORE
						: ColumnTypeRegistry.EXCLUDE,
				(type, map, etp) -> new Rectangle2DFloatArrayColumnType(PCUtils.getArrayDimension(type.get().getType())),
				typeMap);

		ColumnTypeRegistry.registerType(ArrayColumnType.class,
				(clazz, map, etp) -> clazz.isArray() ? ColumnTypeRegistry.TYPE_CATCH_ALL_SCORE : ColumnTypeRegistry.EXCLUDE,
				(type, map, etp) -> {
					final Class<?> arrayClass = (Class<?>) type
							.orElseThrow(() -> new UnsupportedOperationException("ArrayColumnType requires the exact Java type."))
							.getType();

					return new ArrayColumnType<>(this.objectMapper,
							etp.getTypeFor(String.class, new DelegatingHintOwner(Map.of(DefaultTypeHints.JSON, true))),
							(Class<Object[]>) arrayClass);
				},
				typeMap);
	}

	@Override
	public boolean matches(final String protocol) {
		return PostgreSQLDbmsProvider.DBMS_QUALIFIER_NAME.equals(protocol);
	}

}
