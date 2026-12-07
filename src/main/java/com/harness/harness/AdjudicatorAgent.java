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

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * 裁决 Agent：自主决定调用哪些查询工具，Harness 用 预算 + 防复读 + 风险门控 三层约束它。
 * 工具环手写（不用 AiServices 自动工具调用），因为约束必须插在"模型决策"和"工具执行"之间——这是本项目的核心价值。
 *
 * 成本治理（M6）：
 * - 工具返回截断 MAX_TOOL_RESULT：原始 JSON 进对话历史后每轮都要重算 input token，必须控长度
 * - 旧观测折叠 FOLD_AFTER：超过 N 轮后把"最近一轮之前"的工具结果替换为一行标记——已消费的信息不再占上下文
 *   （最近一轮的观测必须保留：它是下一轮决策的唯一依据）
 * - 单任务 token 预算 TOKEN_BUDGET：超预算注入收敛指令强制输出或转人工
 * - 模型 timeout + maxTokens + 超时重试：消灭长尾，防输出失控
 */
@Component
public class AdjudicatorAgent {

    private final ChatModel model;
    private final ToolExecutorWithScope tools;
    private final List<ToolSpecification> toolSpecs;

    private static final int MAX_STEPS = 5;      // 工具调用步数预算
    private static final int MAX_TURNS = 10;     // 模型交互轮次硬上限
    private static final int MAX_TOOL_RESULT = 800;  // 单次工具返回上限（字符）
    private static final int FOLD_AFTER = 3;         // 超过 N 轮后折叠早期工具观测
    private static final long TOKEN_BUDGET = 6000;    // 单任务 token 预算（实测单案例约 2.3k）
    private static final int MAX_RETRIES = 1;        // 模型超时/瞬时错误重试次数
    private static final Duration MODEL_TIMEOUT = Duration.ofSeconds(15);

    /** 本轮裁决的治理观测（评测读取，解释"为什么花了这么多/这么少"） */
    public record RunStats(long tokens, int toolCalls, int toolErrors, int blockedByBudget,
                           int blockedByRepeat, int blockedByStreak, int foldedResults,
                           boolean budgetExceeded, int modelRetries, int modelCalls) {}

    /** 最近一次裁决的治理观测：judge() 内部写入，评测在同线程 submit() 后读取。
     *  不持久化——它是"过程指标"，不是任务状态；要查历史走审计日志。 */
    private static final ThreadLocal<RunStats> LAST_STATS = new ThreadLocal<>();
    public static RunStats lastStats() { return LAST_STATS.get(); }
    public static void clearLastStats() { LAST_STATS.remove(); }

    private static final String SYSTEM_PROMPT = """
        你是电商售后裁决助手。基于工具查到的真实信息，判断一笔售后申请应当如何处理。

        ## 工具使用规则
        1. 每次调用工具前，先说明你需要什么信息、为什么要它。
        2. 同一工具同一参数最多调用 2 次；仍失败就基于已有信息判断。
        3. 工具返回"未找到"时，不要重复查询，在决策中说明信息缺失。
        4. 信息足够时立即输出决策，不要为了"更全面"而多查。
        5. 未发货的订单没有物流信息，不必查询物流。
        6. 工具返回"错误："开头的内容说明参数有误，修正参数后重试一次，不要原样重发。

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
                .timeout(MODEL_TIMEOUT)    // 消灭长尾：超时即降级，不无限等
                .maxTokens(512)            // 决策 JSON 最多几百 token，防输出失控
                .maxRetries(MAX_RETRIES)   // 框架内置重试（瞬时错误）
                .listeners(List.of(new TokenUsageCounter.Listener()))   // token 计量（评测差值法）
                .build();
        this.tools = new ToolExecutorWithScope().register(orderTools, logisticsTools, policyTools);
        this.toolSpecs = tools.specifications();
    }

    /** 执行一次裁决：Intake 之后调用。返回最终输出文本（预期是决策 JSON） */
    public String judge(AfterSaleTaskView task) {
        return judgeWithStats(task).text();
    }

    /** 带治理观测的裁决：评测用 */
    public record Outcome(String text, RunStats stats) {}

    public Outcome judgeWithStats(AfterSaleTaskView task) {
        ToolScopeInjector.set(new com.harness.tool.ToolScope(task.orderId(), task.userId()));
        try {
            ToolGuard guard = new ToolGuard(MAX_STEPS);
            int folded = 0, modelRetries = 0, modelCalls = 0;
            boolean budgetExceeded = false;
            long tokensAtStart = TokenUsageCounter.total();

            List<ChatMessage> messages = new ArrayList<>();
            messages.add(SystemMessage.from(SYSTEM_PROMPT));
            messages.add(UserMessage.from(task.toPromptText()));

            for (int turn = 0; turn < MAX_TURNS; turn++) {
                // token 预算：超了就注入收敛指令（不是直接退出——给模型一次输出决策的机会）
                long used = TokenUsageCounter.total() - tokensAtStart;
                if (used > TOKEN_BUDGET && !budgetExceeded) {
                    budgetExceeded = true;
                    messages.add(UserMessage.from("【系统】token 预算已用尽，请立即基于已有信息输出决策 JSON，或设置 needHuman=true。"));
                }

                // 关键：工具清单必须通过 ChatRequest 的 parameters 传给模型——
                // 不传，模型根本不知道有哪些工具，会用纯文本模仿工具调用
                ChatOutcome outcome = chatWithRetry(messages);
                modelRetries += outcome.retries;
                modelCalls++;
                AiMessage ai = outcome.response.aiMessage();
                messages.add(ai);

                // 没有工具请求 = Agent 认为信息够了，输出即最终决策
                if (!ai.hasToolExecutionRequests()) {
                    RunStats s = stats(guard, tokensAtStart, folded, budgetExceeded, modelRetries, modelCalls);
                    LAST_STATS.set(s);
                    return new Outcome(ai.text(), s);
                }

                // 有工具请求 → 前置拦截 → 执行 → 结果回填
                for (var req : ai.toolExecutionRequests()) {
                    String blocked = guard.check(req.name(), req.arguments());
                    String result;
                    if (blocked != null) {
                        result = blocked;
                    } else {
                        result = tools.execute(req);
                        if (ToolExecutorWithScope.isFailure(result)) guard.recordFailure();
                        else guard.recordSuccess();
                    }
                    result = truncate(result);
                    messages.add(ToolExecutionResultMessage.from(req, result));
                }

                // 旧观测折叠：超过 FOLD_AFTER 轮后，把早期工具结果压成一行（已消费的信息不再占上下文）
                if (turn + 1 >= FOLD_AFTER) folded += foldOldToolResults(messages);
            }
            // 超出硬上限：不崩溃，转人工
            RunStats s = stats(guard, tokensAtStart, folded, budgetExceeded, modelRetries, modelCalls);
            LAST_STATS.set(s);
            return new Outcome(needHumanFallback("超出最大交互轮次"), s);
        } finally {
            ToolScopeInjector.clear();     // ThreadLocal 用完即清：既防内存泄漏也防权限泄漏
        }
    }

    /** 模型调用 + 应用层重试：框架的 maxRetries 覆盖不到的超时再兜一次 */
    private record ChatOutcome(ChatResponse response, int retries) {}

    private ChatOutcome chatWithRetry(List<ChatMessage> messages) {
        int retries = 0;
        while (true) {
            try {
                ChatRequest request = ChatRequest.builder()
                        .messages(messages)
                        .parameters(ChatRequestParameters.builder()
                                .toolSpecifications(toolSpecs)
                                .build())
                        .build();
                return new ChatOutcome(model.chat(request), retries);
            } catch (Exception e) {
                if (retries >= MAX_RETRIES) throw e;
                retries++;
            }
        }
    }

    /**
     * 把"最近一轮之前"的工具结果压成一行标记，返回折叠条数。
     * 末尾这一组（刚执行完、模型还没看过的观测）必须保留——它是下一轮决策的唯一依据；
     * 调用点保证：调用时消息列表正好以本轮工具结果结尾。
     */
    static int foldOldToolResults(List<ChatMessage> messages) {
        int end = messages.size();
        while (end > 0 && messages.get(end - 1) instanceof ToolExecutionResultMessage) end--;
        int folded = 0;
        for (int i = 0; i < end; i++) {
            ChatMessage m = messages.get(i);
            if (m instanceof ToolExecutionResultMessage t) {
                String text = t.text();
                if (text != null && !text.startsWith("[已折叠]")) {
                    messages.set(i, ToolExecutionResultMessage.from(t.toolName(), t.id(), "[已折叠] 早期工具结果，内容已消费"));
                    folded++;
                }
            }
        }
        return folded;
    }

    /** 工具返回截断：超长内容截断并标注（原始 JSON 每轮都要重算 input token） */
    static String truncate(String s) {
        if (s == null) return "";
        return s.length() <= MAX_TOOL_RESULT ? s : s.substring(0, MAX_TOOL_RESULT) + "…[已截断，原长 " + s.length() + "]";
    }

    private RunStats stats(ToolGuard g, long tokensAtStart, int folded, boolean budgetExceeded, int modelRetries,
                           int modelCalls) {
        return new RunStats(TokenUsageCounter.total() - tokensAtStart, g.usedSteps(), g.toolErrors(),
                g.blockedByBudget(), g.blockedByRepeat(), g.blockedByStreak(), folded, budgetExceeded, modelRetries,
                modelCalls);
    }

    private String needHumanFallback(String reason) {
        return "{\"eligible\":false,\"action\":\"REJECT\",\"refundAmount\":0,\"reason\":\""
                + reason + "\",\"confidence\":0.0,\"needHuman\":true}";
    }
}
