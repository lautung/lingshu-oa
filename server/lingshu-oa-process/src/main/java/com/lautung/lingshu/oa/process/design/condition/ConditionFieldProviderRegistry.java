package com.lautung.lingshu.oa.process.design.condition;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 业务字段提供方注册表：按业务类型取目录与取值。首版无业务提供方时自然为空，
 * #577 注册真实报销单提供方即可接入。
 */
@Component
public class ConditionFieldProviderRegistry {

    private final Map<String, ConditionFieldProvider> providers = new LinkedHashMap<>();

    @Autowired
    public ConditionFieldProviderRegistry(ObjectProvider<ConditionFieldProvider> providers) {
        providers.orderedStream().forEach(provider -> {
            if (provider != null && StringUtils.hasText(provider.businessType())) {
                this.providers.putIfAbsent(provider.businessType(), provider);
            }
        });
    }

    /** 测试/扩展可直接以列表构造。 */
    public ConditionFieldProviderRegistry(List<ConditionFieldProvider> providers) {
        if (providers != null) {
            for (ConditionFieldProvider provider : providers) {
                if (provider != null && StringUtils.hasText(provider.businessType())) {
                    this.providers.putIfAbsent(provider.businessType(), provider);
                }
            }
        }
    }

    public List<ConditionFieldDefinition> fieldsFor(String businessType) {
        ConditionFieldProvider provider = provider(businessType);
        return provider == null ? List.of() : provider.fields();
    }

    public Map<String, Object> valuesFor(BusinessConditionContext context) {
        if (context == null) {
            return Map.of();
        }
        ConditionFieldProvider provider = provider(context.businessType());
        if (provider == null) {
            return Map.of();
        }
        Map<String, Object> values = provider.values(context);
        return values == null ? Map.of() : values;
    }

    /** 目录去重合并：同名稳定字段标识只保留先出现的定义。 */
    public static List<ConditionFieldDefinition> merge(
            List<ConditionFieldDefinition> first, List<ConditionFieldDefinition> second) {
        Map<String, ConditionFieldDefinition> merged = new LinkedHashMap<>();
        for (List<ConditionFieldDefinition> source : List.of(
                first == null ? List.<ConditionFieldDefinition>of() : first,
                second == null ? List.<ConditionFieldDefinition>of() : second)) {
            for (ConditionFieldDefinition definition : source) {
                if (definition != null && StringUtils.hasText(definition.field())) {
                    merged.putIfAbsent(definition.field(), definition);
                }
            }
        }
        return new ArrayList<>(merged.values());
    }

    private ConditionFieldProvider provider(String businessType) {
        if (!StringUtils.hasText(businessType)) {
            return null;
        }
        return providers.get(businessType);
    }
}
