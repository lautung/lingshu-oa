package com.lautung.lingshu.oa.support;

import org.flowable.engine.HistoryService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;

/**
 * Flowable 引擎表的跨类清理（#532）：先删除运行时实例与历史实例，再删除全部部署，
 * 避免共享 H2 上下文的合同测试类按执行顺序互相看到残留实例/历史/部署。
 */
public final class FlowableContractSupport {

    private FlowableContractSupport() {
    }

    public static void clearEngineState(RuntimeService runtimeService,
                                        HistoryService historyService,
                                        RepositoryService repositoryService) {
        runtimeService.createProcessInstanceQuery().list()
                .forEach(instance -> runtimeService.deleteProcessInstance(instance.getId(), "contract-reset"));
        historyService.createHistoricProcessInstanceQuery().list()
                .forEach(instance -> historyService.deleteHistoricProcessInstance(instance.getId()));
        repositoryService.createDeploymentQuery().list()
                .forEach(deployment -> repositoryService.deleteDeployment(deployment.getId(), true));
    }
}
