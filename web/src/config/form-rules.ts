/**
 * 配置表单本地必填规则的唯一语义(ADR 0038):字符串按 trim 后判空,镜像服务端
 * `@NotBlank`;数值只在缺省时判空,镜像 `@NotNull`。文案由各 config module 提供,
 * 与服务端 DTO 注解逐字一致——服务端仍是权威,这里只是省一次往返。
 */
export type RuleCallback = (error?: Error) => void

export interface RequiredRule {
  required: true
  type?: 'array'
  validator(rule: unknown, value: unknown, callback: RuleCallback): void
}

export interface LengthRule {
  validator(rule: unknown, value: unknown, callback: RuleCallback): void
}

export interface ValidatorRule {
  validator(rule: unknown, value: unknown, callback: RuleCallback): void
}

export function requiredRule(message: string): RequiredRule {
  return {
    required: true,
    validator(_rule, value, callback) {
      if (value == null || (typeof value === 'string' && !value.trim())) {
        callback(new Error(message))
        return
      }
      callback()
    },
  }
}

/** 多选/集合必填:空数组与缺省同义(镜像服务端「自定部门不能为空」)。 */
export function requiredListRule(message: string): RequiredRule {
  return {
    required: true,
    type: 'array',
    validator(_rule, value, callback) {
      if (!Array.isArray(value) || value.length === 0) {
        callback(new Error(message))
        return
      }
      callback()
    },
  }
}

/** 长度区间:空值交给同类目的 requiredRule,这里不重复报错(镜像服务端 @Size)。 */
export function lengthRule(min: number, max: number, message: string): LengthRule {
  return {
    validator(_rule, value, callback) {
      if (value == null || value === '') {
        callback()
        return
      }
      const length = String(value).length
      if (length < min || length > max) {
        callback(new Error(message))
        return
      }
      callback()
    },
  }
}

/** 枚举值域：空值交给 requiredRule，这里只在有值时比对（镜像服务端 @Min/@Max 或枚举校验）。 */
export function enumRule(values: readonly (string | number)[], message: string): ValidatorRule {
  return {
    validator(_rule, value, callback) {
      if (value === null || value === undefined || value === '') {
        callback()
        return
      }
      if (!values.includes(value as string | number)) {
        callback(new Error(message))
        return
      }
      callback()
    },
  }
}

/** 集合长度上限：非数组交由必填规则处理，超过上限报服务端同名文案。 */
export function listMaxLengthRule(max: number, message: string): ValidatorRule {
  return {
    validator(_rule, value, callback) {
      if (!Array.isArray(value)) {
        callback()
        return
      }
      if (value.length > max) {
        callback(new Error(message))
        return
      }
      callback()
    },
  }
}
