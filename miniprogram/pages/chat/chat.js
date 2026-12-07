// pages/chat/chat.js
// 多轮会话问答页（M8）：对接后端 /qa/session 与 /qa/ask，全部请求走统一封装（自动带 JWT）。
const { baseUrl } = require('../../utils/config.js');
const { request } = require('../../utils/request.js');

/** 生成本轮幂等键：同一次提交重复到达时后端只会处理一次。 */
function newRequestId() {
    return 'mp-' + Date.now() + '-' + Math.floor(Math.random() * 1000000);
}

Page({

    data: {
        sessions: [],
        sessionTitles: [],
        currentIndex: -1,
        session: null,
        messages: [],
        input: '',
        sending: false,
        notice: '',
        noticeType: '',
        loading: true,
        scrollTarget: ''
    },

    onLoad: function () {
        this.bootstrap();
    },

    onShow: function () {
        if (!this.data.sessions.length) {
            this.bootstrap();
        }
    },

    /** 首次进入：先取会话列表，没有会话就创建一个，避免「静默无会话」。 */
    bootstrap: function () {
        // onLoad 与 onShow 可能都在首次进入时触发；不加这个闸门会并发创建两个会话。
        if (this._bootstrapping) {
            return;
        }
        this._bootstrapping = true;
        var that = this;
        request({
            url: baseUrl + '/qa/session',
            method: 'GET',
            success: function (res) {
                var sessions = Array.isArray(res.data) ? res.data : [];
                if (!sessions.length) {
                    that.createSession();
                    return;
                }
                that.applySessions(sessions, 0);
            },
            fail: function () {
                that.setData({
                    loading: false,
                    notice: '会话列表加载失败，请检查网络或稍后重试',
                    noticeType: 'error'
                });
            },
            complete: function () {
                that._bootstrapping = false;
            }
        });
    },

    applySessions: function (sessions, index) {
        var safeIndex = index >= 0 && index < sessions.length ? index : 0;
        var titles = sessions.map(function (item) {
            var name = item.title && item.title.trim() ? item.title : '未命名会话';
            return name + (item.status === 'CLOSED' ? '（已关闭）' : '');
        });
        this.setData({
            sessions: sessions,
            sessionTitles: titles,
            currentIndex: safeIndex,
            session: sessions[safeIndex] || null,
            loading: false,
            notice: '',
            noticeType: ''
        });
        if (sessions[safeIndex]) {
            this.loadMessages(sessions[safeIndex].sessionId);
        } else {
            this.setData({ messages: [] });
        }
    },

    createSession: function () {
        var that = this;
        request({
            url: baseUrl + '/qa/session',
            method: 'POST',
            data: { title: '' },
            success: function (res) {
                if (!res.data || !res.data.sessionId) {
                    that.setData({ loading: false, notice: '创建会话失败，请稍后重试', noticeType: 'error' });
                    return;
                }
                var sessions = [res.data].concat(that.data.sessions);
                that.applySessions(sessions, 0);
            },
            fail: function () {
                that.setData({ loading: false, notice: '创建会话失败，请稍后重试', noticeType: 'error' });
            }
        });
    },

    switchSession: function (e) {
        var index = Number(e.detail.value);
        if (Number.isNaN(index)) {
            return;
        }
        var sessions = this.data.sessions;
        var titles = sessions.map(function (item) {
            return item.title && item.title.trim() ? item.title : '未命名会话';
        });
        this.setData({ sessionTitles: titles });
        this.applySessions(sessions, index);
    },

    loadMessages: function (sessionId) {
        var that = this;
        request({
            url: baseUrl + '/qa/session/' + sessionId + '/messages?limit=50',
            method: 'GET',
            success: function (res) {
                var list = Array.isArray(res.data) ? res.data : [];
                var messages = list.map(function (item) {
                    return Object.assign({}, item, {
                        isUser: item.role === 'USER',
                        evidence: item.evidence || [],
                        showEvidence: false,
                        statusText: that.statusText(item)
                    });
                });
                that.setData({ messages: messages });
                that.scrollToBottom(messages);
            },
            fail: function () {
                that.setData({ notice: '历史消息加载失败', noticeType: 'error' });
            }
        });
    },

    /** 把状态码翻译成用户能看懂的一句话，避免直接把枚举抛到界面上。 */
    statusText: function (item) {
        if (item.role !== 'ASSISTANT') {
            return '';
        }
        if (item.status === 'SUCCESS') {
            if (item.degraded) {
                return '已降级：模型生成不可用，以下为知识库原文';
            }
            if (item.answerMode === 'DIRECT') {
                return '知识库直接回答';
            }
            if (item.answerMode === 'GENERATED') {
                return item.modelMode === 'MOCK' ? '基于证据生成（模拟模型）' : '基于证据生成';
            }
            return '已回答';
        }
        if (item.status === 'INSUFFICIENT') {
            return '证据不足，已拒答';
        }
        if (item.errorCode === 'LLM_DISABLED') {
            return '已检索到证据，但模型生成未启用';
        }
        if (item.errorCode === 'LLM_CALL_FAILED') {
            return '模型调用失败';
        }
        if (item.errorCode === 'LLM_OUTPUT_REJECTED') {
            return '生成结果未通过真实性校验，已拒绝';
        }
        return item.message || '处理失败';
    },

    onInput: function (e) {
        this.setData({ input: e.detail.value });
    },

    toggleEvidence: function (e) {
        var index = Number(e.currentTarget.dataset.index);
        var messages = this.data.messages;
        if (!messages[index]) {
            return;
        }
        messages[index].showEvidence = !messages[index].showEvidence;
        this.setData({ messages: messages });
    },

    send: function () {
        var that = this;
        var question = (this.data.input || '').trim();
        var session = this.data.session;
        if (!question || this.data.sending) {
            return;
        }
        if (!session) {
            this.setData({ notice: '请先创建或选择一个会话', noticeType: 'error' });
            return;
        }
        if (session.status === 'CLOSED') {
            this.setData({ notice: '该会话已关闭，请新建会话后再提问', noticeType: 'error' });
            return;
        }

        this.setData({ sending: true, notice: '', noticeType: '' });
        request({
            url: baseUrl + '/qa/ask',
            method: 'POST',
            data: {
                question: question,
                sessionId: session.sessionId,
                requestId: newRequestId()
            },
            success: function (res) {
                var body = res.data || {};
                var notice = '';
                var type = '';
                if (body.degraded) {
                    notice = '模型生成暂不可用，已回退为知识库原文（未做推断）';
                    type = 'warn';
                } else if (body.status === 'INSUFFICIENT') {
                    notice = body.message || '知识库中没有可以支撑该问题的依据';
                    type = 'warn';
                } else if (body.status === 'ERROR') {
                    notice = body.message || '本轮问答未完成';
                    type = 'error';
                }
                that.setData({ input: '', sending: false, notice: notice, noticeType: type });
                that.loadMessages(session.sessionId);
                that.refreshSession(session.sessionId);
            },
            fail: function () {
                that.setData({
                    sending: false,
                    notice: '网络异常，本轮问题未提交成功，可重新发送',
                    noticeType: 'error'
                });
            }
        });
    },

    /** 刷新会话头部（轮数、状态），同时更新列表中的对应项。 */
    refreshSession: function (sessionId) {
        var that = this;
        request({
            url: baseUrl + '/qa/session/' + sessionId,
            method: 'GET',
            success: function (res) {
                var session = res.data;
                if (!session) {
                    return;
                }
                var sessions = that.data.sessions.map(function (item) {
                    return item.sessionId === sessionId ? session : item;
                });
                var index = that.data.currentIndex;
                that.setData({ sessions: sessions, session: sessions[index] || session });
            }
        });
    },

    resetContext: function () {
        var that = this;
        var session = this.data.session;
        if (!session) {
            return;
        }
        wx.showModal({
            title: '重置上下文',
            content: '重置后本轮之后的提问不再引用之前的对话，历史消息仍保留。确认继续？',
            success: function (res) {
                if (!res.confirm) {
                    return;
                }
                request({
                    url: baseUrl + '/qa/session/' + session.sessionId + '/reset',
                    method: 'POST',
                    data: {},
                    success: function () {
                        that.setData({ notice: '上下文已重置，历史消息仍然保留', noticeType: 'warn' });
                        that.refreshSession(session.sessionId);
                    },
                    fail: function () {
                        that.setData({ notice: '重置失败，请稍后重试', noticeType: 'error' });
                    }
                });
            }
        });
    },

    closeSession: function () {
        var that = this;
        var session = this.data.session;
        if (!session) {
            return;
        }
        wx.showModal({
            title: '关闭会话',
            content: '关闭后不能再在该会话里提问，历史仍可查看。确认关闭？',
            success: function (res) {
                if (!res.confirm) {
                    return;
                }
                request({
                    url: baseUrl + '/qa/session/' + session.sessionId + '/close',
                    method: 'POST',
                    data: {},
                    success: function () {
                        that.setData({ notice: '会话已关闭，可新建会话继续提问', noticeType: 'warn' });
                        that.refreshSession(session.sessionId);
                    },
                    fail: function () {
                        that.setData({ notice: '关闭失败，请稍后重试', noticeType: 'error' });
                    }
                });
            }
        });
    },

    scrollToBottom: function (messages) {
        if (!messages || !messages.length) {
            return;
        }
        var last = messages[messages.length - 1];
        this.setData({ scrollTarget: 'msg-' + (last.messageId || messages.length - 1) });
    }
});
