package com.example.springboot.dto;

/**
 * 单个检索来源的状态记录，随问答响应一起返回，便于前端提示与后端排查。
 *
 * <p>{@code message} 只放安全文案（例如「查询失败」），不包含异常堆栈、SQL 或连接串。
 */
public class RetrievalSource {

  /** 来源类型：FAQ / TEMPLATE / GRAPH。 */
  private String sourceType;

  /** 本轮状态。 */
  private SourceStatus status;

  /** 本轮该来源产出的可用证据条数。 */
  private int count;

  /** 安全说明。 */
  private String message;

  public RetrievalSource() {
  }

  public RetrievalSource(String sourceType, SourceStatus status, int count, String message) {
    this.sourceType = sourceType;
    this.status = status;
    this.count = count;
    this.message = message;
  }

  /** 便捷构造：成功但无命中。 */
  public static RetrievalSource empty(String sourceType, String message) {
    return new RetrievalSource(sourceType, SourceStatus.EMPTY, 0, message);
  }

  /** 便捷构造：查询失败。 */
  public static RetrievalSource failed(String sourceType, String message) {
    return new RetrievalSource(sourceType, SourceStatus.FAILED, 0, message);
  }

  public boolean isFailed() {
    return status == SourceStatus.FAILED;
  }

  public String getSourceType() {
    return sourceType;
  }

  public void setSourceType(String sourceType) {
    this.sourceType = sourceType;
  }

  public SourceStatus getStatus() {
    return status;
  }

  public void setStatus(SourceStatus status) {
    this.status = status;
  }

  public int getCount() {
    return count;
  }

  public void setCount(int count) {
    this.count = count;
  }

  public String getMessage() {
    return message;
  }

  public void setMessage(String message) {
    this.message = message;
  }
}
