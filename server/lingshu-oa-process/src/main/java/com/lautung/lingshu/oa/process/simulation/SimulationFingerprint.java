package com.lautung.lingshu.oa.process.simulation;

import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.model.process.ProcessTemplateDef;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 模拟内容指纹（#581，ADR 0095）：只覆盖会改变模拟路径与结果的已保存内容——设计定义
 * （流程/条件/审批人/自审策略）、表单定义与模板用途/业务类型（决定业务条件字段目录）。
 * 修改任一项都会得到不同指纹，旧模拟结果不得继续有效；#582 发布前按同一指纹核对。
 */
public final class SimulationFingerprint {

    private static final String VERSION_TAG = "simulation-fingerprint-v1";

    private SimulationFingerprint() {
    }

    /** 按已保存版本内容计算 SHA-256 十六进制指纹。 */
    public static String compute(ProcessTemplate version, ProcessTemplateDef def) {
        return compute(version, def, def == null ? null : def.getBusinessType());
    }

    /**
     * 带已解析业务类型的指纹：模拟按模板用途优先、缺失时回落业务绑定解析业务字段目录，
     * 绑定变化导致目录变化时同样必须改变指纹。
     */
    public static String compute(ProcessTemplate version, ProcessTemplateDef def,
                                 String resolvedBusinessType) {
        Map<String, Object> material = new LinkedHashMap<>();
        material.put("designDefinition", version == null ? null : version.getDesignDefinition());
        material.put("formProps", version == null ? null : version.getFormProps());
        material.put("formOptions", version == null ? null : version.getFormOptions());
        material.put("purpose", def == null ? null : def.getPurpose());
        material.put("businessType", resolvedBusinessType);
        StringBuilder canonical = new StringBuilder(VERSION_TAG).append('\n');
        for (Map.Entry<String, Object> entry : material.entrySet()) {
            canonical.append(entry.getKey()).append('=')
                    .append(entry.getValue() == null ? "<null>" : entry.getValue())
                    .append('\n');
        }
        return sha256Hex(canonical.toString());
    }

    static String sha256Hex(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                hex.append(Character.forDigit((b >> 4) & 0xf, 16));
                hex.append(Character.forDigit(b & 0xf, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}
