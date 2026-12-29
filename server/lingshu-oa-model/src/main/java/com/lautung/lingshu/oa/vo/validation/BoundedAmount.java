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
import java.math.BigDecimal;

/**
 * 金额约束（#501）：单条约束按「下限 → 上限 → 小数位」顺序最多报一条文案，避免多条
 * JSR-303 注解同时命中时顺序不稳定，也避免 20 位整数在 {@code @Digits(integer = 19)}
 * 上先报「最多两位小数」而不是「超出上限」。{@code null} 交由 {@code @NotNull} 或
 * 选填语义处理。
 */
@Documented
@Constraint(validatedBy = BoundedAmount.Validator.class)
@Target({ElementType.FIELD, ElementType.METHOD, ElementType.PARAMETER, ElementType.ANNOTATION_TYPE})
@Retention(RetentionPolicy.RUNTIME)
public @interface BoundedAmount {

    /** 是否要求严格大于 0；设为 false 时只拒绝负数（0 合法）。 */
    boolean positiveOnly() default false;

    String max() default "999999999999.99";

    int maxScale() default 2;

    String minMessage();

    String maxMessage();

    String scaleMessage();

    String message() default "金额不合法";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<BoundedAmount, BigDecimal> {

        private boolean positiveOnly;
        private BigDecimal maxAmount;
        private int maxScale;
        private String minMessage;
        private String maxMessage;
        private String scaleMessage;

        @Override
        public void initialize(BoundedAmount annotation) {
            this.positiveOnly = annotation.positiveOnly();
            this.maxAmount = new BigDecimal(annotation.max());
            this.maxScale = annotation.maxScale();
            this.minMessage = annotation.minMessage();
            this.maxMessage = annotation.maxMessage();
            this.scaleMessage = annotation.scaleMessage();
        }

        @Override
        public boolean isValid(BigDecimal value, ConstraintValidatorContext context) {
            if (value == null) {
                return true;
            }
            String violation = null;
            if (positiveOnly ? value.signum() <= 0 : value.signum() < 0) {
                violation = minMessage;
            } else if (value.compareTo(maxAmount) > 0) {
                violation = maxMessage;
            } else if (value.scale() > maxScale) {
                violation = scaleMessage;
            }
            if (violation == null) {
                return true;
            }
            context.disableDefaultConstraintViolation();
            context.buildConstraintViolationWithTemplate(violation).addConstraintViolation();
            return false;
        }
    }
}
