package com.harness.harness;

import com.harness.task.AfterSaleTaskView;
import com.harness.tool.OrderTools;
import com.harness.tool.LogisticsTools;
import com.harness.tool.PolicyTools;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.openai.OpenAiChatModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 裁决 Agent：自主决定调用哪些查询工具，Harness 用 预算 + 防复读 + 风险门控 三层约束它。
 * 工具环手写（不用 AiServices 自动工具调用），因为约束必须插在"模型决策"和"工具执行"之间——这是本项目的核心价值。
 */
@Component
public class AdjudicatorAgent {

    private final ChatModel model;
    private final ToolExecutorWithScope tools;
    private final List<ToolSpecification> toolSpecs;

    private static final int MAX_STEPS = 5;    // 工具调用步数预算
    private static final int MAX_TURNS = 10;   // 模型交互轮次硬上限

    private static final String SYSTEM_PROMPT = """
        你是电商售后裁决助手。基于工具查到的真实信息，判断一笔售后申请应当如何处理。

        ## 工具使用规则
        1. 每次调用工具前，先说明你需要什么信息、为什么要它。
        2. 同一工具同一参数最多调用 2 次；仍失败就基于已有信息判断。
        3. 工具返回"未找到"时，不要重复查询，在决策中说明信息缺失。
        4. 信息足够时立即输出决策，不要为了"更全面"而多查。
        5. 未发货的订单没有物流信息，不必查询物流。

        ## 输出要求
        信息足够时，输出且仅输出如下 JSON（不要有任何其他文字）：
        {
          "eligible": true,
          "action": "REFUND_FULL",
          "refundAmount": 0,
          "reason": "一句话依据",
          "confidence": 0.9,
          "needHuman": false
        }
        action 只能是 REFUND_FULL / REFUND_PARTIAL / RETURN_THEN_REFUND / REJECT 之一。
        信息不足或需要人工核实时，设 needHuman=true 并说明原因。
        """;

    public AdjudicatorAgent(@Value("${deepseek.api-key}") String apiKey,
                            @Value("${deepseek.base-url}") String baseUrl,
                            OrderTools orderTools,
                            LogisticsTools logisticsTools,
                            PolicyTools policyTools) {
        this.model = OpenAiChatModel.builder()
                .apiKey(apiKey)
                .baseUrl(baseUrl)
                .modelName("deepseek-chat")
                .temperature(0.0)          // 裁决要可复现
                .listeners(List.of(new TokenUsageCounter.Listener()))   // token 计量（评测差值法）
                .build();
        this.tools = new ToolExecutorWithScope().register(orderTools, logisticsTools, policyTools);
        this.toolSpecs = tools.specifications();
    }

    /** 执行一次裁决：Intake 之后调用。返回最终输出文本（预期是决策 JSON） */
    public String judge(AfterSaleTaskView task) {
        // 作用域注入：模型能填的只有工具参数，作用域它碰不到
        ToolScopeInjector.set(new com.harness.tool.ToolScope(task.orderId(), task.userId()));
        try {
            ToolGuard guard = new ToolGuard(MAX_STEPS);
            List<ChatMessage> messages = new ArrayList<>();
            messages.add(SystemMessage.from(SYSTEM_PROMPT));
            messages.add(UserMessage.from(task.toPromptText()));

            for (int turn = 0; turn < MAX_TURNS; turn++) {
                // 关键：工具清单必须通过 ChatRequest 的 parameters 传给模型——
                // 不传，模型根本不知道有哪些工具，会用纯文本模仿工具调用
                ChatRequest request = ChatRequest.builder()
                        .messages(messages)
                        .parameters(ChatRequestParameters.builder()
                                .toolSpecifications(toolSpecs)
                                .build())
                        .build();
                ChatResponse resp = model.chat(request);
                AiMessage ai = resp.aiMessage();
                messages.add(ai);

                // 没有工具请求 = Agent 认为信息够了，输出即最终决策
                if (!ai.hasToolExecutionRequests()) {
                    return ai.text();
                }

                // 有工具请求 → 前置拦截 → 执行 → 结果回填
                for (var req : ai.toolExecutionRequests()) {
                    String blocked = guard.check(req.name(), req.arguments());
                    String result = (blocked != null) ? blocked : tools.execute(req);
                    messages.add(ToolExecutionResultMessage.from(req, result));
                }
            }
            // 超出硬上限：不崩溃，转人工
            return needHumanFallback("超出最大交互轮次");
        } finally {
            ToolScopeInjector.clear();     // ThreadLocal 用完即清：既防内存泄漏也防权限泄漏
        }
    }

    private String needHumanFallback(String reason) {
        return "{\"eligible\":false,\"action\":\"REJECT\",\"refundAmount\":0,\"reason\":\""
                + reason + "\",\"confidence\":0.0,\"needHuman\":true}";
    }
}
