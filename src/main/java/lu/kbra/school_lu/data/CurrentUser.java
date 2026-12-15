package lu.kbra.school_lu.data;

import static java.lang.annotation.RetentionPolicy.RUNTIME;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;

@Documented
@Retention(RUNTIME)
@Target(ElementType.PARAMETER)
public @interface CurrentUser {

	enum Temporary {
		DENY,
		RESUME,
		CREATE
	}

	Temporary temporary() default Temporary.DENY;

}
