package lu.kbra.school_lu.db.type;

import java.io.IOException;
import java.lang.reflect.Type;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import lu.kbra.pclib.db.domain.column.type.ColumnType;
import lu.kbra.pclib.db.domain.column.type.EncodingType;
import lu.kbra.pclib.db.exception.DecodeFailedException;
import lu.kbra.pclib.db.exception.EncodeFailedException;

import lombok.Getter;
import lombok.NonNull;

/**
 * Remove this when bumping to PCLib v1.2.5
 */
public class ArrayColumnType<T> implements ColumnType<T[], String> {

	private final ObjectMapper objectMapper;

	@Getter
	private final EncodingType<String> encodingType;

	private final Class<T[]> javaType;

	public ArrayColumnType(final ObjectMapper objectMapper, final EncodingType<String> jsonEncodingType, final Class<T[]> javaType) {
		this.objectMapper = objectMapper;
		this.encodingType = jsonEncodingType;
		this.javaType = javaType;
	}

	@Override
	public @NonNull T[] decode(@NonNull final String value, final Type type) {
		try {
			return this.objectMapper.readValue(value, this.objectMapper.getTypeFactory().constructType(type));
		} catch (final IOException e) {
			throw new DecodeFailedException("Couldn't decode JSON.", e);
		}
	}

	@Override
	public @NonNull String encode(@NonNull final T[] value) {
		try {
			return this.objectMapper.writeValueAsString(value);
		} catch (final JsonProcessingException e) {
			throw new EncodeFailedException("Couldn't generate JSON.", e);
		}
	}

	@Override
	public Class<T[]> getJavaType() {
		return this.javaType;
	}

	@Override
	public Class<String> getJdbcType() {
		return String.class;
	}
}
