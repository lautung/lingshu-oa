package com.lautung.lingshu.oa.process.attachment;

import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 业务附件访问端口注册表（#383，ADR 0072）：启动时收集全部
 * {@link BusinessAttachmentAccessPort} bean，按业务类型索引。
 *
 * <p>同一业务类型注册两个端口是装配错误，启动即失败；没注册的业务类型调用方按
 * 「不存在」拒绝（{@link #canUpload}/{@link #canDownload} 答 false）。
 */
@Component
public class BusinessAttachmentAccessRegistry {

    private final Map<String, BusinessAttachmentAccessPort> portsByType;

    public BusinessAttachmentAccessRegistry(List<BusinessAttachmentAccessPort> ports) {
        Map<String, BusinessAttachmentAccessPort> collected = new HashMap<>();
        for (BusinessAttachmentAccessPort port : ports) {
            BusinessAttachmentAccessPort previous = collected.putIfAbsent(port.businessType(), port);
            if (previous != null) {
                throw new IllegalStateException("同一业务类型注册了多个附件访问端口: " + port.businessType());
            }
        }
        this.portsByType = Map.copyOf(collected);
    }

    /** 无注册端口返回 {@code null}，调用方据此按拒绝处理。 */
    public BusinessAttachmentAccessPort get(String businessType) {
        return businessType == null ? null : portsByType.get(businessType);
    }

    /** 已注册的全部业务类型（测试与诊断用）。 */
    public List<String> registeredTypes() {
        return portsByType.keySet().stream().sorted().collect(Collectors.toList());
    }
}
