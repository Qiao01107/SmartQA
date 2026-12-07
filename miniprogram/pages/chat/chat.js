// pages/chat/chat.js
//
// M8 修正后：本页不再注册为小程序页面，也不再有任何入口跳转到这里。
// 智能问答能力已并入原有问答首页（pages/home），本页源码仅作对照与回滚参考保留。
// 为避免「同一套逻辑两份实现」，这里不再自带会话/问答代码，全部复用 utils/qa.js。
const qa = require('../../utils/qa.js');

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

    bootstrap: function () {
        if (this._bootstrapping) {
            return;
        }
        this._bootstrapping = true;
        var that = this;
        qa.listSessions(20, function (err, sessions) {
            that._bootstrapping = false;
            if (err) {
                that.setData({ loading: false, notice: '会话列表加载失败，请检查网络或稍后重试', noticeType: 'error' });
                return;
            }
            if (!sessions.length) {
                that.createSession();
                return;
            }
            that.applySessions(sessions, 0);
        });
    },

    applySessions: function (sessions, index) {
        var safeIndex = index >= 0 && index < sessions.length ? index : 0;
        this.setData({
            sessions: sessions,
            sessionTitles: sessions.map(qa.sessionLabel),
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
        qa.createSession('', function (err, session) {
            if (err || !session) {
                that.setData({ loading: false, notice: '创建会话失败，请稍后重试', noticeType: 'error' });
                return;
            }
            that.applySessions([session].concat(that.data.sessions), 0);
        });
    },

    switchSession: function (e) {
        var index = Number(e.detail.value);
        if (isNaN(index)) {
            return;
        }
        this.applySessions(this.data.sessions, index);
    },

    loadMessages: function (sessionId) {
        var that = this;
        qa.fetchMessages(sessionId, qa.DEFAULT_MESSAGE_LIMIT, function (err, list) {
            if (err) {
                that.setData({ notice: '历史消息加载失败', noticeType: 'error' });
                return;
            }
            qa.listCollectibles(function (cerr, items) {
                var messages = qa.decorateMessages(list, items || []);
                that.setData({ messages: messages });
                that.scrollToBottom(messages);
            });
        });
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
        var patch = {};
        patch['messages[' + index + '].showEvidence'] = !messages[index].showEvidence;
        this.setData(patch);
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
        qa.ask({
            question: question,
            sessionId: session.sessionId,
            requestId: qa.newRequestId()
        }, function (err, result) {
            if (err || !result.ok) {
                that.setData({
                    sending: false,
                    notice: err ? '网络异常，本轮问题未提交成功，可重新发送' : ((result.body || {}).message || '本轮问答未完成'),
                    noticeType: 'error'
                });
                that.loadMessages(session.sessionId);
                return;
            }
            var desc = qa.describeResult(result.body);
            that.setData({ input: '', sending: false, notice: desc.notice, noticeType: desc.noticeType });
            that.loadMessages(session.sessionId);
            that.refreshSession(session.sessionId);
        });
    },

    refreshSession: function (sessionId) {
        var that = this;
        qa.fetchSession(sessionId, function (err, session) {
            if (err || !session) {
                return;
            }
            var sessions = that.data.sessions.map(function (item) {
                return item.sessionId === sessionId ? session : item;
            });
            var index = that.data.currentIndex;
            that.setData({ sessions: sessions, session: sessions[index] || session });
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
                qa.resetContext(session.sessionId, function (err) {
                    if (err) {
                        that.setData({ notice: '重置失败，请稍后重试', noticeType: 'error' });
                        return;
                    }
                    that.setData({ notice: '上下文已重置，历史消息仍然保留', noticeType: 'warn' });
                    that.refreshSession(session.sessionId);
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
                qa.closeSession(session.sessionId, function (err) {
                    if (err) {
                        that.setData({ notice: '关闭失败，请稍后重试', noticeType: 'error' });
                        return;
                    }
                    that.setData({ notice: '会话已关闭，可新建会话继续提问', noticeType: 'warn' });
                    that.refreshSession(session.sessionId);
                });
            }
        });
    },

    scrollToBottom: function (messages) {
        if (!messages || !messages.length) {
            return;
        }
        this.setData({ scrollTarget: 'msg-' + (messages.length - 1) });
    }
});
