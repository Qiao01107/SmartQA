<template>
    <div>
        <div class="crumbs">
            <el-breadcrumb separator="/">
                <el-breadcrumb-item> <i class="el-icon-lx-cascades"></i> neo4j图形界面 </el-breadcrumb-item>
            </el-breadcrumb>
        </div>
        <div class="handle-box">
            <el-input
                @keyup.enter="handleRelation"
                v-model="entityContent"
                placeholder="请输入要查询的实体名称"
                class="handle-input mr10"
                style="width: 400px"
            >
                <template #prepend>
                    <el-select v-model="IsSelected" style="width: 100px" clearable="true">
                        <el-option v-for="(item, index) in select" :key="item" :value="item" :label="item" class="labelClass"></el-option>
                    </el-select>
                </template>
            </el-input>

            <el-input
                @keyup.enter="handleRelation"
                v-model="relationContent"
                placeholder="请输入要查询的关系名称"
                class="handle-input mr10"
                style="margin-left: 30px; width: 400px"
            >
                <template #prepend>
                    <el-select v-model="relationIsSelected" style="width: 100px" clearable="true">
                        <el-option v-for="(item, index) in relationSelect" :key="item" :value="item" :label="item" class="labelClass"></el-option>
                    </el-select>
                </template>
            </el-input>

            <el-button type="primary" icon="el-icon-search" @click="handleRelation">查找</el-button>
            <el-input-number v-model="num" :step="10" style="margin-left: 20px" :min="20" :max="200"></el-input-number>
        </div>
        <div class="graph-tip">
            图谱数据由后端只读接口提供（实体/关系表），浏览器不再直接连接 Neo4j，也不保存数据库密码。
        </div>
        <graph-view
            :nodes="graphNodes"
            :edges="graphEdges"
            height="500px"
            :loading="graphLoading"
            :error="graphError"
            empty-text="暂无可展示的图谱数据；请先在实体表/关系表中维护数据"
        />

        <el-card class="evidence-card" shadow="never">
            <template #header>
                <div class="evidence-header">
                    <span>问答证据检索（M3 知识图谱可解释问答）</span>
                    <span class="evidence-hint">输入自然语言问题，查看命中的实体与真实图谱三元组</span>
                </div>
            </template>

            <div class="handle-box">
                <el-input
                    v-model="kgQuestion"
                    placeholder="例如：张三的职称是什么？"
                    class="handle-input mr10"
                    style="width: 420px"
                    clearable
                    @keyup.enter="searchEvidence"
                />
                <el-button type="primary" icon="el-icon-search" :loading="kgLoading" @click="searchEvidence">
                    检索证据
                </el-button>
            </div>

            <div v-if="kgError" class="evidence-error">{{ kgError }}</div>
            <div v-else-if="!kgSearched" class="evidence-empty">
                尚未检索。输入问题后点击「检索证据」，结果来自知识图谱的真实关系。
            </div>
            <div v-else-if="!kgEvidences.length" class="evidence-empty">
                暂无图谱依据：未在知识图谱中检索到与该问题匹配的实体关系。系统不会补造证据。
            </div>
            <template v-else>
                <div class="evidence-summary">命中 {{ kgEvidences.length }} 条图谱证据</div>
                <el-table :data="kgEvidences" size="small" border class="evidence-table">
                    <el-table-column type="index" label="#" width="55"></el-table-column>
                    <el-table-column prop="content" label="证据内容" min-width="220"></el-table-column>
                    <el-table-column label="三元组" min-width="240">
                        <template #default="{ row }">
                            <span v-if="row.triple">
                                {{ row.triple.subject }} → {{ row.triple.relation }} → {{ row.triple.object }}
                            </span>
                        </template>
                    </el-table-column>
                    <el-table-column prop="sourceId" label="来源标识（真实 bid / 关系）" min-width="280"></el-table-column>
                </el-table>
                <graph-view
                    :nodes="kgNodes"
                    :edges="kgEdges"
                    height="320px"
                    empty-text="暂无三元组可展示"
                />
            </template>
        </el-card>
    </div>
</template>
<script>
import { defineAsyncComponent } from 'vue';
import { loadGraph, filterGraph, evidenceToGraph } from '../../utils/graphData';
// 图谱组件依赖 vis-network（约 600KB），改为异步加载，进入本页时才下载。
const GraphView = defineAsyncComponent(() => import('../common/GraphView.vue'));

export default {
    name: 'Neo4j',
    components: { GraphView },
    data() {
        return {
            relationContent: '',
            entityContent: '',
            num: 20,
            select: [],
            relationSelect: [],
            relationIsSelected: '',
            IsSelected: '',
            graphNodes: [],
            graphEdges: [],
            graphLoading: false,
            graphError: '',
            fullGraph: { nodes: [], edges: [] },
            // M3 问答证据检索：与上方图谱浏览相互独立，互不影响。
            kgQuestion: '',
            kgLoading: false,
            kgError: '',
            kgSearched: false,
            kgEvidences: [],
            kgNodes: [],
            kgEdges: []
        };
    },
    methods: {
        loadLabels() {
            this.$axios
                .post('/api/get_entity_label')
                .then(res => {
                    this.select = res.data || [];
                })
                .catch(() => {
                    this.select = [];
                });
            this.$axios
                .post('/api/get_relation_label', {})
                .then(res => {
                    this.relationSelect = res.data || [];
                })
                .catch(() => {
                    this.relationSelect = [];
                });
        },
        reloadGraph() {
            this.graphLoading = true;
            this.graphError = '';
            loadGraph(this.$axios)
                .then(graph => {
                    this.fullGraph = graph;
                    this.applyFilter();
                })
                .catch(() => {
                    this.fullGraph = { nodes: [], edges: [] };
                    this.graphNodes = [];
                    this.graphEdges = [];
                    this.graphError = '图谱数据加载失败，请确认后端已启动并已登录。';
                })
                .then(() => {
                    this.graphLoading = false;
                });
        },
        applyFilter() {
            const graph = filterGraph(this.fullGraph, {
                entityLabel: this.IsSelected,
                entityName: this.entityContent,
                relationLabel: this.relationIsSelected,
                relationName: this.relationContent,
                limit: this.num
            });
            this.graphNodes = graph.nodes;
            this.graphEdges = graph.edges;
        },
        handleRelation() {
            this.applyFilter();
        },
        handleLabel() {
            this.applyFilter();
        },
        /**
         * 检索问答证据（M3）。
         *
         * 走 /kg_evidence：它复用统一问答链路的图谱证据检索，返回结构与 /qa/ask 的
         * evidence[] 完全一致，这里只负责展示，不重新组装证据。
         */
        searchEvidence() {
            const question = (this.kgQuestion || '').trim();
            if (!question) {
                this.kgError = '请先输入问题';
                return;
            }
            this.kgLoading = true;
            this.kgError = '';
            this.$axios
                .post('/api/kg_evidence', { question })
                .then(res => {
                    const evidences = (res.data && res.data.evidences) || [];
                    const graph = evidenceToGraph(evidences);
                    this.kgEvidences = evidences;
                    this.kgNodes = graph.nodes;
                    this.kgEdges = graph.edges;
                    this.kgSearched = true;
                })
                .catch(err => {
                    // 图谱不可用必须说清是「查询失败」，不能显示成「没有依据」。
                    const message = err && err.response && err.response.data && err.response.data.message;
                    this.kgEvidences = [];
                    this.kgNodes = [];
                    this.kgEdges = [];
                    this.kgSearched = false;
                    this.kgError = '证据检索失败：' + (message || '请确认后端与 Neo4j 已启动');
                })
                .then(() => {
                    this.kgLoading = false;
                });
        }
    },
    mounted() {
        this.loadLabels();
        this.reloadGraph();
    }
};
</script>

<style scoped>
.selectClass {
    width: 70px;
}
.handle-input {
    width: 300px;
}
.labelClass {
    color: #011608;
}
.graph-tip {
    margin: 12px 0;
    color: #909399;
    font-size: 13px;
}
.evidence-card {
    margin-top: 20px;
}
.evidence-header {
    display: flex;
    align-items: baseline;
    flex-wrap: wrap;
    gap: 12px;
}
.evidence-hint {
    color: #909399;
    font-size: 13px;
    font-weight: normal;
}
.evidence-summary {
    margin: 12px 0 8px;
    color: #606266;
    font-size: 13px;
}
.evidence-empty {
    margin: 12px 0;
    padding: 16px;
    color: #909399;
    font-size: 13px;
    text-align: center;
    background: #fafafa;
    border: 1px dashed #dcdfe6;
    border-radius: 4px;
}
.evidence-error {
    margin: 12px 0;
    padding: 12px 16px;
    color: #f56c6c;
    font-size: 13px;
    background: #fef0f0;
    border: 1px solid #fde2e2;
    border-radius: 4px;
}
.evidence-table {
    margin-bottom: 12px;
}
.red {
    color: #ff0000;
}
.mr10 {
    margin-right: 10px;
}
</style>
