package db.h2migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

/**
 * 审批异常清单页面与异常改派按钮点种子（#602，P4b）：新增独立页面
 * {@code /system/processMgr/exception} 与按钮点 {@code process:exception:reassign}，
 * 并显式补授 {@code super_admin}。
 *
 * <p>纯种子 DML 按仓库标准放 {@code db/seed/}，SQL 全部由 {@code NOT EXISTS} 守住。
 */
public class V173__ApprovalExceptionMenu extends BaseJavaMigration {

    private static final String SEED_RESOURCE = "db/seed/approval_exception_menu_v173.sql";

    @Override
    public void migrate(Context context) throws Exception {
        ScriptUtils.executeSqlScript(context.getConnection(), new ClassPathResource(SEED_RESOURCE));
    }
}
