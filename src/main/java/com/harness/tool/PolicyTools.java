package com.harness.tool;

import com.harness.harness.ToolScopeInjector;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import org.springframework.stereotype.Component;

@Component
public class PolicyTools {

    @Tool("查询店铺的售后规则。在判断是否应同意退款、退款比例之前必须先调用")
    public String queryShopPolicy(@P("订单号") String orderId) {
        ToolScope scope = ToolScopeInjector.current();
        if (scope == null) return "系统错误：作用域缺失";
        if (!orderId.equals(scope.orderId())) return "拒绝：越权查询";
        return """
            {"shopPolicy":[
              "未签收且未发货：可全额退款",
              "已签收7天内：质量问题全额退款；非质量问题需退货后退款",
              "已签收超过7天：不支持仅退款",
              "签收状态显示'本人签收'但用户称未收到货：转人工核实物流凭证"
            ]}""";
    }
}
