package com.harness.recovery;

import com.harness.task.TaskService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * 启动恢复入口：应用就绪后，在后台守护线程里扫描非终态任务并恢复。
 * 两个设计决策：① 不阻塞启动（守护线程，挂了不影响服务）；② 限流 max-tasks（防一次恢复太多拖垮启动）。
 */
@Component
public class StartupRecoveryRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(StartupRecoveryRunner.class);

    private final TaskService taskService;

    public StartupRecoveryRunner(TaskService taskService) { this.taskService = taskService; }

    @Override
    public void run(ApplicationArguments args) {
        Thread t = new Thread(() -> {
            try {
                String summary = taskService.recover();
                log.info("[启动恢复] {}", summary);
            } catch (Exception e) {
                log.error("[启动恢复] 恢复流程异常，保留现场待下次启动", e);
            }
        }, "startup-recovery");
        t.setDaemon(true);
        t.start();
        log.info("[启动恢复] 已在后台线程启动");
    }
}