// ============================================================
// SmartQA 开发测试图谱数据（Neo4j Cypher）
// 仅用于本地开发与联调测试，请勿导入生产环境。
// 使用方式：neo4j-shell / Cypher Shell / HTTP API 执行。
// ============================================================

// 清理旧的开发测试数据（仅删除本示例涉及的节点，避免误删业务数据）
MATCH (n) WHERE n.name IN ['张三', '李四', '教授', '副教授', '计算机学院', '软件工程'] DETACH DELETE n;

// 实体节点（label 与 name 用于图谱问答匹配；bid 为业务标识，
// 统一问答链路的图谱证据按 bid 生成 sourceId，缺 bid 的节点会被跳过）
CREATE (:Person {name: '张三', bid: 1});
CREATE (:Person {name: '李四', bid: 4});
CREATE (:Title {name: '教授', bid: 2});
CREATE (:Title {name: '副教授', bid: 5});
CREATE (:Department {name: '计算机学院', bid: 3});
CREATE (:Major {name: '软件工程', bid: 6});

// 关系（用于 /apart 问答链路：张三的职称是教授）
MATCH (a:Person {name: '张三'}), (b:Title {name: '教授'})
CREATE (a)-[:职称 {name: '职称'}]->(b);

MATCH (a:Person {name: '李四'}), (b:Title {name: '副教授'})
CREATE (a)-[:职称 {name: '职称'}]->(b);

MATCH (a:Person {name: '张三'}), (b:Department {name: '计算机学院'})
CREATE (a)-[:所属 {name: '所属'}]->(b);

MATCH (a:Department {name: '计算机学院'}), (b:Major {name: '软件工程'})
CREATE (a)-[:开设 {name: '开设'}]->(b);

// 概念关系补充：软件工程 → 计算机学院（通用知识，可回答）
MATCH (a:Major {name: '软件工程'}), (b:Department {name: '计算机学院'})
CREATE (a)-[:所属 {name: '所属'}]->(b);
