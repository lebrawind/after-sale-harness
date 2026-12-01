package com.harness.tool;

import com.harness.harness.ToolScopeInjector;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import org.springframework.stereotype.Component;
import java.util.Map;

@Component
public class LogisticsTools {

    private static final Map<String, String> LOGISTICS = Map.of(
        "A1001", "{\"orderId\":\"A1001\",\"carrier\":\"顺丰\",\"status\":\"SIGNED\",\"lastNode\":\"已签收，签收人：本人\",\"signedDays\":7}",
        "A1002", "{\"orderId\":\"A1002\",\"carrier\":\"中通\",\"status\":\"IN_TRANSIT\",\"lastNode\":\"运输中：北京转运中心\"}",
        "A1003", "{\"orderId\":\"A1003\",\"carrier\":null,\"status\":\"NO_RECORD\"}"
    );

    @Tool("查询订单的物流状态。未发货的订单不会有物流记录")
    public String queryLogistics(@P("订单号") String orderId) {
        ToolScope scope = ToolScopeInjector.current();
        if (scope == null) return "系统错误：作用域缺失";
        if (orderId == null || orderId.isBlank()) return "参数错误：订单号不能为空";
        if (!orderId.equals(scope.orderId())) return "拒绝：越权查询，你只能查询订单 " + scope.orderId();
        String log = LOGISTICS.get(orderId);
        return log == null ? "未找到物流信息：" + orderId : log;
    }
}
