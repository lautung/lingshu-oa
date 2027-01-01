package db.h2migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

/**
 * 审批模板模拟运行按钮点种子（#581，ADR 0095）：在 {@code /system/processSet/processTemplate}
 * 页面下新增 {@code process:template:simulate} 按钮点，并显式补授 {@code super_admin}。
 *
 * <p>纯种子 DML 按仓库标准放 {@code db/seed/}，SQL 全部由 {@code NOT EXISTS} 守住，
 * 空库与既有库重复执行都不会多出行。
 */
public class V162__ProcessTemplateSimulationMenu extends BaseJavaMigration {

    private static final String SEED_RESOURCE = "db/seed/process_template_simulation_menu_v162.sql";

    @Override
    public void migrate(Context context) throws Exception {
        ScriptUtils.executeSqlScript(context.getConnection(), new ClassPathResource(SEED_RESOURCE));
    }
}
