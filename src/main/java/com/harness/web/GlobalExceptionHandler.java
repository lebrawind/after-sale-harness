package com.harness.web;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * 全局异常处理：把内部异常翻译成对调用方有意义的 HTTP 语义。
 * 从旧项目迁移并扩展：冲突类错误返回 409（而非笼统 500），让客服端能区分"重复点击"和"真故障"。
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    /** 参数错误（入口校验）：400 */
    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public String badRequest(IllegalArgumentException e) {
        return e.getMessage();
    }

    /** 路径/参数类型转换失败（如把审批 id 传成 "APPROVAL_ID"）：400 */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public String typeMismatch(MethodArgumentTypeMismatchException e) {
        return "参数类型错误: " + e.getName();
    }

    /**
     * 状态冲突（IllegalStateException）：409 Conflict
     * 典型场景：重复审批（"审批单已被处理"）、乐观锁并发冲突（"状态已被修改"）。
     * 409 告诉调用方"你操作的对象状态和你以为的不一致"——语义比 500 精确得多。
     */
    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<String> conflict(IllegalStateException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(e.getMessage());
    }
}
