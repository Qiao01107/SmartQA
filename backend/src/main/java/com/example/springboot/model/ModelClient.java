package com.example.springboot.model;

/**
 * 与服务商无关的模型调用接口。
 *
 * <p>编排层（{@code QaService}）只依赖本接口，<b>不</b>依赖任何供应商 SDK：
 * 换供应商只替换实现，不改问答流程；本阶段只有 {@link MockModelClient} 与
 * {@link DisabledModelClient} 两个实现，<b>不预建</b>尚未确定协议的供应商类。
 *
 * <p>契约（实现方与调用方都必须遵守）：
 * <ol>
 *   <li>实现方不得访问数据库、知识图谱或检索服务，也不得执行 Cypher——
 *       模型只能读 {@link ModelRequest#getEvidence()} 里给定的内容；</li>
 *   <li>实现方不得决定「有没有权限回答」：是否调用、能否引用由编排层与证据门禁决定；</li>
 *   <li>实现方<b>不得吞掉异常冒充成功</b>：任何失败都必须返回 {@code success=false} 并给出
 *       {@link ModelErrorType}，由编排层决定如何对外表达；</li>
 *   <li>实现方必须如实标注 {@link ModelMode}，Mock 永远是 {@code MOCK}。</li>
 * </ol>
 */
public interface ModelClient {

  /**
   * 基于给定证据生成回答。
   *
   * @param request 调用输入，不能为 null
   * @return 调用结果，永不为 null（失败也返回对象，不抛业务异常）
   */
  ModelResult generate(ModelRequest request);
}
