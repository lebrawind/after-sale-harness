package com.harness.tool;

import com.harness.harness.ToolScopeInjector;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import org.springframework.stereotype.Component;
import java.util.Map;

/** 订单查询：确定性服务。LLM 只能填 orderId，作用域由系统从 ThreadLocal 注入 */
@Component
public class OrderTools {

    // 模拟订单库。真实场景这里是订单服务的 RPC/DB
    private static final Map<String, String> ORDERS = Map.of(
        "A1001", "{\"orderId\":\"A1001\",\"amount\":299.00,\"status\":\"DELIVERED\",\"signedAt\":\"2026-11-20\",\"item\":\"无线耳机\"}",
        "A1002", "{\"orderId\":\"A1002\",\"amount\":899.00,\"status\":\"SHIPPED\",\"signedAt\":null,\"item\":\"跑步鞋\"}",
        "A1003", "{\"orderId\":\"A1003\",\"amount\":59.90,\"status\":\"NOT_SHIPPED\",\"signedAt\":null,\"item\":\"手机壳\"}"
    );

    @Tool("查询订单的金额、发货状态、签收时间。orderId 必须是本次售后申请对应的订单号")
    public String queryOrder(@P("订单号") String orderId) {
        ToolScope scope = ToolScopeInjector.current();          // 系统注入，模型碰不到
        if (scope == null) return "系统错误：作用域缺失";
        if (orderId == null || orderId.isBlank()) return "参数错误：订单号不能为空";
        if (!orderId.equals(scope.orderId())) return "拒绝：越权查询，你只能查询订单 " + scope.orderId();
        String order = ORDERS.get(orderId);
        return order == null ? "未找到订单：" + orderId : order;
    }
}
