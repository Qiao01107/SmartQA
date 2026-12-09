// pages/history/history.js
// 历史页：区分两类记录，避免混在一起。
// 1) 智能问答会话（M2 起落库的会话，含多轮上下文与证据）——点击回到「对话」页并切到该会话；
// 2) 旧版单轮搜索历史（chatting 表只存了问题）——只展示问题，不为了「恢复答案」再调一次问答接口。
const { baseUrl } = require('../../utils/config.js');
const { request } = require('../../utils/request.js');
const qa = require('../../utils/qa.js');

const app = getApp();

Page({

    data: {
        sessions: [],
        sessionTitles: [],
        sessionLoading: true,
        sessionError: '',
        question: [],
        historyLoading: true
    },

    onLoad: function () {
        this.loadSessions();
        this.loadLegacyHistory();
    },

    onShow: function () {
        // 从对话页返回时刷新，保证轮数与状态是最新的。
        this.loadSessions();
    },

    /* ---------- 新：智能问答会话 ---------- */

    loadSessions: function () {
        var that = this;
        qa.listSessions(20, function (err, sessions) {
            if (err) {
                that.setData({
                    sessionLoading: false,
                    sessionError: qa.isAuthExpired(err) ? '' : '会话列表加载失败'
                });
                return;
            }
            that.setData({
                sessions: sessions.map(function (item) {
                    return {
                        sessionId: item.sessionId,
                        label: qa.sessionTitle(item),
                        statusLabel: item.status === 'CLOSED' ? '已关闭' : '进行中',
                        turnCount: item.turnCount || 0,
                        activeLabel: item.lastActiveAt || item.createdAt || '',
                        // 展开态与消息缓存放在列表项里，收起再展开不必重复请求。
                        expanded: false,
                        detailLoading: false,
                        detailError: '',
                        messages: []
                    };
                }),
                sessionLoading: false,
                sessionError: ''
            });
        });
    },

    tapSession: function (e) {
        var sessionId = e.currentTarget.dataset.sessionid;
        if (!sessionId) {
            return;
        }
        // 对话页是 tabBar 页面，不能带参数跳转：用 globalData 传一次「要打开哪个会话」。
        app.globalData.pendingSessionId = sessionId;
        wx.switchTab({
            url: '/pages/home/home'
        });
    },

    /**
     * 就地展开某条会话的问答与证据。
     *
     * 整行仍是「回到对话页继续追问」，右侧文字只负责展开/收起，所以用 catchtap
     * 阻止冒泡，避免点展开时被 tapSession 带到对话页。
     */
    toggleSessionDetail: function (e) {
        var index = Number(e.currentTarget.dataset.index);
        if (isNaN(index) || !this.data.sessions[index]) {
            return;
        }
        var session = this.data.sessions[index];
        if (session.expanded) {
            this.setData({ ['sessions[' + index + '].expanded']: false });
            return;
        }
        // 已经加载过就直接展开；首次展开才请求，避免每次点开都打一次接口。
        if (session.messages.length) {
            this.setData({ ['sessions[' + index + '].expanded']: true });
            return;
        }
        this.loadSessionDetail(index, session.sessionId);
    },

    loadSessionDetail: function (index, sessionId) {
        var that = this;
        this.setData({
            ['sessions[' + index + '].expanded']: true,
            ['sessions[' + index + '].detailLoading']: true,
            ['sessions[' + index + '].detailError']: ''
        });
        qa.fetchMessages(sessionId, qa.DEFAULT_MESSAGE_LIMIT, function (err, list) {
            if (err) {
                that.setData({
                    ['sessions[' + index + '].detailLoading']: false,
                    ['sessions[' + index + '].detailError']: qa.isAuthExpired(err) ? '' : '对话记录加载失败'
                });
                return;
            }
            // 复用对话页同一套视图模型：角色、改写标记、evidence 都在里面，
            // 历史页不再自己拼一遍证据结构，两边展示口径保持一致。
            that.setData({
                ['sessions[' + index + '].detailLoading']: false,
                ['sessions[' + index + '].messages']: qa.decorateMessages(list, [])
            });
        });
    },

    toggleDetailEvidence: function (e) {
        var si = Number(e.currentTarget.dataset.si);
        var mi = Number(e.currentTarget.dataset.mi);
        var session = this.data.sessions[si];
        if (!session || !session.messages[mi]) {
            return;
        }
        this.setData({
            ['sessions[' + si + '].messages[' + mi + '].showEvidence']:
                !session.messages[mi].showEvidence
        });
    },

    /* ---------- 旧：单轮搜索历史 ---------- */

    loadLegacyHistory: function () {
        var that = this;
        request({
            url: baseUrl + '/wechat_chatting',
            data: { phone: app.globalData.phone || '' },
            method: 'POST',
            header: { 'Content-Type': 'application/json' },
            success: function (res) {
                that.setData({
                    question: Array.isArray(res.data) ? res.data : [],
                    historyLoading: false
                });
            },
            fail: function () {
                that.setData({ historyLoading: false });
            }
        });
    },

    /**
     * 旧记录只保存了问题，没有保存当时的回答。
     * 这里只展示问题原文，不再调用 /apart 重新生成一个「看起来像历史」的答案。
     */
    objectTap: function (e) {
        var question = e.currentTarget.dataset.question;
        if (!question) {
            return;
        }
        wx.navigateTo({
            url: '/pages/simplequestion/simplequestion?question=' + encodeURIComponent(question) + '&answer='
        });
    },

    clean: function () {
        var that = this;
        wx.showModal({
            title: '提示！',
            showCancel: true,
            content: '确认清除旧版搜索历史吗？智能问答会话属于审计数据，不在清除范围内。',
            success: function (res) {
                if (!res.confirm) {
                    return;
                }
                request({
                    url: baseUrl + '/clearHistory',
                    data: { phone: app.globalData.phone || '' },
                    method: 'POST',
                    header: { 'Content-Type': 'application/json' },
                    success: function () {
                        wx.showToast({ title: '已清除旧版搜索历史', icon: 'none' });
                        that.loadLegacyHistory();
                    },
                    fail: function () {
                        wx.showToast({ title: '清除失败，请稍后重试', icon: 'none' });
                    }
                });
            }
        });
    }
});
