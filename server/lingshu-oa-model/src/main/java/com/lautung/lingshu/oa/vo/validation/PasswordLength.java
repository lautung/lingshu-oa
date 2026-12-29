package com.lautung.lingshu.oa.vo.validation;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 密码长度区间约束（#478）：与 {@code SysUserResetPasswordRequest}/{@code RegisterVo}/
 * {@code ProfilePasswordRequest} 对齐 6–100 位；{@code null} 或纯空白串交由 {@code @NotBlank}/
 * {@link NotBlankIfPresent} 单独报「密码不能为空」，避免 2 个空格等短空白串同时触发两条冲突文案。
 */
@Documented
@Constraint(validatedBy = PasswordLength.Validator.class)
@Target({ElementType.FIELD, ElementType.METHOD, ElementType.PARAMETER, ElementType.ANNOTATION_TYPE})
@Retention(RetentionPolicy.RUNTIME)
public @interface PasswordLength {

    int min() default 6;

    int max() default 100;

    String message() default "密码长度必须在 6 到 100 位之间";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<PasswordLength, CharSequence> {

        private int min;
        private int max;

        @Override
        public void initialize(PasswordLength annotation) {
            this.min = annotation.min();
            this.max = annotation.max();
        }

        @Override
        public boolean isValid(CharSequence value, ConstraintValidatorContext context) {
            if (value == null || value.toString().isBlank()) {
                return true;
            }
            int length = value.length();
            return length >= min && length <= max;
        }
    }
}
