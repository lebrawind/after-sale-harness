package com.harness.task;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 模拟退款服务。真实场景这里是支付网关的 RPC。
 * 幂等键 = taskId：同一任务无论被重放多少次（恢复、重试），支付侧按幂等键去重，不会重复打款。
 */
@Component
public class RefundExecutor {

    private static final Logger log = LoggerFactory.getLogger(RefundExecutor.class);

    public void refund(long taskId, String orderId, double amount) {
        try { Thread.sleep(800); } catch (InterruptedException e) {   // 模拟远程调用耗时
            Thread.currentThread().interrupt();
        }
        log.info("[退款] task={} order={} amount={} 幂等键=task:{} → 成功", taskId, orderId, amount, taskId);
    }
}
