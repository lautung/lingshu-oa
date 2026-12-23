package com.lautung.lingshu.oa.process.config;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Configuration;

/**
 * process 域的 Mapper 注册。附件 Mapper（{@code com.lautung.lingshu.oa.process.attachment}）与
 * 流程 Mapper 同属 process 域，分两段扫描：
 *
 * <ul>
 *   <li>{@code process.mapper} 不限定 {@code markerInterface}：{@code ProcessOrgReadMapper} 是只读
 *       跨表小读，不继承 {@code BaseMapper}（与 notice 的 {@code NoticeUserMapper} 同一约定，
 *       #456/ADR 0086）；该包内只有 Mapper 接口。</li>
 *   <li>{@code process.attachment} 保留 {@code markerInterface = BaseMapper.class}：同包还有
 *       {@code AttachmentObjectStore}/{@code BusinessAttachmentAccessPort} 等业务接口，不能
 *       被当成 Mapper 注册。</li>
 * </ul>
 */
@Configuration
@MapperScan(basePackages = "com.lautung.lingshu.oa.process.mapper")
@MapperScan(basePackages = "com.lautung.lingshu.oa.process.attachment", markerInterface = BaseMapper.class)
public class ProcessMapperConfiguration {
}
