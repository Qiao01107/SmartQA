package com.example.springboot.dto;

/**
 * 图谱三元组（M3）：subject -[relation]-&gt; object。
 *
 * <p>三个元素都取自真实图谱记录，缺失时如实为 null，绝不补造：
 * <ul>
 *   <li>{@code subjectBid}/{@code objectBid} 来自节点属性 {@code bid}；</li>
 *   <li>{@code relationId} 来自 Neo4j 的 {@code elementId(r)}（图内唯一，非业务主键）。</li>
 * </ul>
 *
 * <p>{@code direction} 记录本次三元组相对于用户提问实体的方向：
 * {@code OUTGOING} 表示实体是主语（张三的职称），{@code INCOMING} 表示实体是宾语（谁属于计算机学院）。
 * 方向不改变三元组本身的主语/宾语，只说明它是怎么被问出来的。
 */
public class GraphTriple {

  /** 主语节点名。 */
  private String subject;

  /** 主语节点 bid（真实属性，可能为 null）。 */
  private Long subjectBid;

  /** 关系类型（{@code type(r)}）。 */
  private String relation;

  /** 关系实例标识（{@code elementId(r)}，可能为 null）。 */
  private String relationId;

  /** 宾语节点名。 */
  private String object;

  /** 宾语节点 bid（真实属性，可能为 null）。 */
  private Long objectBid;

  /** 相对提问实体的方向：OUTGOING / INCOMING。 */
  private String direction;

  /** 同名候选节点数量；1 表示无歧义。 */
  private int ambiguousCandidates = 1;

  public GraphTriple() {
  }

  public GraphTriple(String subject, Long subjectBid, String relation, String relationId,
      String object, Long objectBid, String direction, int ambiguousCandidates) {
    this.subject = subject;
    this.subjectBid = subjectBid;
    this.relation = relation;
    this.relationId = relationId;
    this.object = object;
    this.objectBid = objectBid;
    this.direction = direction;
    this.ambiguousCandidates = ambiguousCandidates;
  }

  public String getSubject() {
    return subject;
  }

  public void setSubject(String subject) {
    this.subject = subject;
  }

  public Long getSubjectBid() {
    return subjectBid;
  }

  public void setSubjectBid(Long subjectBid) {
    this.subjectBid = subjectBid;
  }

  public String getRelation() {
    return relation;
  }

  public void setRelation(String relation) {
    this.relation = relation;
  }

  public String getRelationId() {
    return relationId;
  }

  public void setRelationId(String relationId) {
    this.relationId = relationId;
  }

  public String getObject() {
    return object;
  }

  public void setObject(String object) {
    this.object = object;
  }

  public Long getObjectBid() {
    return objectBid;
  }

  public void setObjectBid(Long objectBid) {
    this.objectBid = objectBid;
  }

  public String getDirection() {
    return direction;
  }

  public void setDirection(String direction) {
    this.direction = direction;
  }

  public int getAmbiguousCandidates() {
    return ambiguousCandidates;
  }

  public void setAmbiguousCandidates(int ambiguousCandidates) {
    this.ambiguousCandidates = ambiguousCandidates;
  }
}
