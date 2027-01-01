package com.lautung.lingshu.oa.config.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.config.mapper.ConfigMapper;
import com.lautung.lingshu.oa.model.system.SysConfig;
import org.springframework.stereotype.Repository;
import org.springframework.util.StringUtils;

import java.util.Optional;

/**
 * 参数持久化入口（#445，ADR 0086）：条件筛选、分页与键查重收在这里，
 * service 不再构造 Wrapper。
 */
@Repository
public class ConfigRepository extends CrudRepository<ConfigMapper, SysConfig> {

    /** 管理页分页：键/名称模糊筛选，按 id 升序。 */
    public IPage<SysConfig> pageByFilter(Page<SysConfig> page, String configKey, String configName) {
        LambdaQueryWrapper<SysConfig> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(configKey)) {
            wrapper.apply("LOWER(config_key) LIKE LOWER(CONCAT('%', {0}, '%'))", configKey);
        }
        if (StringUtils.hasText(configName)) {
            wrapper.apply("LOWER(config_name) LIKE LOWER(CONCAT('%', {0}, '%'))", configName);
        }
        wrapper.orderByAsc(SysConfig::getId);
        return baseMapper.selectPage(page, wrapper);
    }

    /** 按参数键取值；不存在返回空。 */
    public Optional<SysConfig> findByKey(String configKey) {
        return getOneOpt(new LambdaQueryWrapper<SysConfig>()
                .eq(SysConfig::getConfigKey, configKey), false);
    }

    /** 按主键行锁读（{@code FOR UPDATE}）；不存在或已删返回空。调用方保证为事务内首条 DB 查询。 */
    public Optional<SysConfig> lockByIdForUpdate(Long id) {
        return getOneOpt(new LambdaQueryWrapper<SysConfig>()
                .eq(SysConfig::getId, id)
                .last("FOR UPDATE"), false);
    }

    /** 参数键是否已被占用；编辑时排除自身行。 */
    public boolean existsByKey(String configKey, Long excludeId) {
        LambdaQueryWrapper<SysConfig> query = new LambdaQueryWrapper<SysConfig>()
                .eq(SysConfig::getConfigKey, configKey);
        if (excludeId != null) {
            query.ne(SysConfig::getId, excludeId);
        }
        return baseMapper.selectCount(query) > 0;
    }
}
