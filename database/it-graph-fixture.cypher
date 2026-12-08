// ============================================================
// SmartQA 隔离测试图谱夹具（仅用于本地/CI 的临时 Neo4j 实例）
// ------------------------------------------------------------
// 与 database/dev-test-graph.cypher 的实体和关系一致，区别只有一点：
// 这里显式写入业务标识 bid，因为 sourceId 形如 bid:1|rel:职称|bid:2，
// 没有 bid 的节点无法生成可追溯来源（GraphEvidenceService 会直接跳过）。
//
// 该文件不含任何凭据、不含真实业务数据，可安全入库。
// 执行方式（临时实例）：
//   docker exec -i <container> cypher-shell -u neo4j -p <pwd> < it-graph-fixture.cypher
// ============================================================

MATCH (n) WHERE n.name IN ['张三', '李四', '教授', '副教授', '计算机学院', '软件工程']
DETACH DELETE n;

CREATE (:Person {name: '张三', bid: 1});
CREATE (:Title {name: '教授', bid: 2});
CREATE (:Department {name: '计算机学院', bid: 3});
CREATE (:Person {name: '李四', bid: 4});
CREATE (:Title {name: '副教授', bid: 5});
CREATE (:Major {name: '软件工程', bid: 6});

MATCH (a:Person {name: '张三'}), (b:Title {name: '教授'})
CREATE (a)-[:职称 {name: '职称'}]->(b);

MATCH (a:Person {name: '李四'}), (b:Title {name: '副教授'})
CREATE (a)-[:职称 {name: '职称'}]->(b);

MATCH (a:Person {name: '张三'}), (b:Department {name: '计算机学院'})
CREATE (a)-[:所属 {name: '所属'}]->(b);

MATCH (a:Department {name: '计算机学院'}), (b:Major {name: '软件工程'})
CREATE (a)-[:开设 {name: '开设'}]->(b);

// 概念实体之间的关系：用于「软件工程属于哪个学院」这类通用知识问题。
// 注意：本夹具中的 Person 节点只用于验证「人员身份类问题必须拒答」的护栏，
// 不属于知识库可回答范围。
MATCH (a:Major {name: '软件工程'}), (b:Department {name: '计算机学院'})
CREATE (a)-[:所属 {name: '所属'}]->(b);
