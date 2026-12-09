// pages/home/home.js
// 原有问答首页（tabBar「对话」）。
//
// M8 修正：智能问答不再是一个独立聊天业务，而是本页原有问答能力的升级。
// 文字与语音提问统一走 POST /qa/ask（带 sessionId / requestId / isVoice），
// 会话、上下文、历史、证据、降级提示都在这一页内完成；视觉沿用原有气泡与输入栏。
const { baseUrl, XUNFEI_APP_ID } = require('../../utils/config.js');
const { request } = require('../../utils/request.js');
const qa = require('../../utils/qa.js');

const app = getApp();
const recorderManager = wx.getRecorderManager();

/** 语音 socket 发送的安全包装：连接已关闭时 send 会抛错，不能让它中断录音回调。 */
function socketSend(payload) {
    if (!wxst) {
        return false;
    }
    try {
        wxst.send(payload);
        return true;
    } catch (e) {
        console.log('语音识别发送失败', e);
        return false;
    }
}

// 讯飞语音识别参数，保持与改造前一致。
const searchoptions = {
    duration: 60000,   // 指定录音的时长，单位 ms
    sampleRate: 8000,  // 采样率
    numberOfChannels: 1, // 录音通道数
    encodeBitRate: 48000, // 编码码率
    format: 'PCM',     // 音频格式
    frameSize: 5       // 指定帧大小，单位 KB
};

var wxst = null;      // 语音识别 websocket
var audioStatus = 0;  // 音频帧状态
var iatResult = [];   // 识别结果分片

Page({

    data: {
        // 会话
        sessions: [],
        sessionTitles: [],
        currentIndex: -1,
        session: null,
        currentSessionTitle: '',
        messages: [],
        loading: true,
        loadingEarlier: false,
        hasMore: false,
        sending: false,
        notice: '',
        noticeType: '',

        // 输入
        nowInput: 1,        // 1 键盘 2 语音 3 语音识别结果确认
        inputVal: '',
        voiceResult: '',
        shows: false,

        // 热搜
        hotyes: 0,
        hotQuestions: [],

        toView: ''
    },

    onLoad: function () {
        this.setData({ nowInput: 1 });
        this.setupRecorder();
        this.setupSocketHandlers();
        this.bootstrapSessions();
    },

    onShow: function () {
        this.loadHotQuestions();
        // 历史页选择某个新会话后回到本页：直接切到该会话，而不是新开一个。
        if (app.globalData && app.globalData.pendingSessionId) {
            var target = app.globalData.pendingSessionId;
            app.globalData.pendingSessionId = null;
            this.openSessionById(target);
        }
    },

    /** 离开页面时释放录音与 socket，避免后台仍占用麦克风/连接。 */
    onUnload: function () {
        try {
            recorderManager.stop();
        } catch (e) {
            console.log('停止录音失败', e);
        }
        if (wxst) {
            try {
                wxst.close();
            } catch (e) {
                console.log('关闭语音连接失败', e);
            }
            wxst = null;
        }
        if (wx.offSocketMessage) {
            wx.offSocketMessage();
        }
        if (wx.offSocketClose) {
            wx.offSocketClose();
        }
        if (wx.offSocketError) {
            wx.offSocketError();
        }
        if (wx.offSocketOpen) {
            wx.offSocketOpen();
        }
    },

    /* ==================== 会话 ==================== */

    /** 进入页面时取会话列表；没有会话就停在欢迎态，等首次提问时自动创建。 */
    bootstrapSessions: function () {
        if (this._booting) {
            return;
        }
        this._booting = true;
        var that = this;
        qa.listSessions(20, function (err, sessions) {
            that._booting = false;
            if (err) {
                that.setData({
                    loading: false,
                    notice: qa.isAuthExpired(err) ? '' : '会话加载失败，请检查网络后重试',
                    noticeType: qa.isAuthExpired(err) ? '' : 'error'
                });
                return;
            }
            if (!sessions.length) {
                that.setData({
                    loading: false,
                    sessions: [],
                    sessionTitles: [],
                    currentIndex: -1,
                    session: null,
                    currentSessionTitle: '',
                    messages: []
                });
                return;
            }
            // 历史页可能指定了要打开的会话：列表回来后优先定位到它，而不是默认第一条。
            var index = 0;
            if (that._pendingSessionId) {
                var found = that.indexOfSession(sessions, that._pendingSessionId);
                if (found >= 0) {
                    index = found;
                }
                that._pendingSessionId = null;
            }
            that.applySession(sessions, index);
        });
    },

    indexOfSession: function (sessions, sessionId) {
        for (var i = 0; i < (sessions || []).length; i++) {
            if (sessions[i].sessionId === sessionId) {
                return i;
            }
        }
        return -1;
    },

    applySession: function (sessions, index) {
        var safeIndex = index >= 0 && index < sessions.length ? index : 0;
        var current = sessions[safeIndex] || null;
        this.setData({
            sessions: sessions,
            sessionTitles: sessions.map(qa.sessionLabel),
            currentIndex: safeIndex,
            session: current,
            currentSessionTitle: current ? qa.sessionLabel(current) : '',
            loading: false,
            notice: '',
            noticeType: ''
        });
        if (current) {
            this.loadMessages(current.sessionId);
        } else {
            this.setData({ messages: [] });
        }
    },

    openSessionById: function (sessionId) {
        var that = this;
        this._pendingSessionId = sessionId;
        // 会话列表还在加载：交给 bootstrapSessions 的回到逻辑定位，避免被默认第一条覆盖。
        if (this.data.loading) {
            return;
        }
        var index = this.indexOfSession(this.data.sessions, sessionId);
        if (index >= 0) {
            this._pendingSessionId = null;
            this.applySession(this.data.sessions, index);
            return;
        }
        // 列表里没有（例如刚在别处创建）：重新拉一次列表再定位。
        qa.listSessions(20, function (err, list) {
            if (err) {
                return;
            }
            var found = that.indexOfSession(list, sessionId);
            that._pendingSessionId = null;
            that.applySession(list, found >= 0 ? found : 0);
        });
    },

    createSession: function () {
        var that = this;
        if (this.data.sending) {
            wx.showToast({ title: '正在回答，请稍候', icon: 'none' });
            return;
        }
        qa.createSession('', function (err, session) {
            if (err || !session) {
                that.setData({
                    notice: qa.isAuthExpired(err) ? '' : '新建会话失败，请稍后重试',
                    noticeType: qa.isAuthExpired(err) ? '' : 'error'
                });
                return;
            }
            var sessions = [session].concat(that.data.sessions);
            that.applySession(sessions, 0);
            that.setData({ notice: '已新建会话，上下文从零开始', noticeType: 'warn' });
        });
    },

    switchSession: function (e) {
        var index = Number(e.detail.value);
        if (isNaN(index) || index === this.data.currentIndex) {
            return;
        }
        if (this.data.sending) {
            wx.showToast({ title: '正在回答，请稍候', icon: 'none' });
            return;
        }
        this.applySession(this.data.sessions, index);
    },

    resetContext: function () {
        var that = this;
        var session = this.data.session;
        if (!session) {
            this.setData({ notice: '当前还没有会话，直接提问会自动创建', noticeType: 'warn' });
            return;
        }
        wx.showModal({
            title: '重置上下文',
            content: '重置后新的提问不再引用之前的对话，历史消息仍然保留。确认继续？',
            success: function (res) {
                if (!res.confirm) {
                    return;
                }
                qa.resetContext(session.sessionId, function (err) {
                    if (err) {
                        that.setData({
                            notice: qa.isAuthExpired(err) ? '' : '重置失败，请稍后重试',
                            noticeType: qa.isAuthExpired(err) ? '' : 'error'
                        });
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
                        that.setData({
                            notice: qa.isAuthExpired(err) ? '' : '关闭失败，请稍后重试',
                            noticeType: qa.isAuthExpired(err) ? '' : 'error'
                        });
                        return;
                    }
                    that.setData({ notice: '会话已关闭，可新建会话继续提问', noticeType: 'warn' });
                    that.refreshSession(session.sessionId);
                });
            }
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
            that.setData({
                sessions: sessions,
                sessionTitles: sessions.map(qa.sessionLabel),
                session: sessions[index] || session,
                currentSessionTitle: qa.sessionLabel(sessions[index] || session)
            });
        });
    },

    /* ==================== 消息 ==================== */

    loadMessages: function (sessionId) {
        if (!sessionId) {
            this.setData({ messages: [], hasMore: false });
            return;
        }
        var that = this;
        var limit = qa.DEFAULT_MESSAGE_LIMIT;
        // 会话切换很快时，旧请求可能后返回；用序号丢弃过期响应，避免上下文串到别的会话。
        var seq = (this._msgSeq || 0) + 1;
        this._msgSeq = seq;
        qa.fetchMessages(sessionId, limit, function (err, list) {
            if (seq !== that._msgSeq) {
                return;
            }
            if (err) {
                that.setData({
                    notice: qa.isAuthExpired(err) ? '' : (err.message || '历史消息加载失败'),
                    noticeType: qa.isAuthExpired(err) ? '' : 'error'
                });
                return;
            }
            qa.listCollectibles(function (cerr, items) {
                if (seq !== that._msgSeq) {
                    return;
                }
                var messages = qa.decorateMessages(list, items || []);
                // 后端按正序返回；第一条即当前窗口最早的消息，作为「加载更早」的游标。
                that._oldestMessageId = list.length ? list[0].messageId : null;
                that.setData({
                    messages: messages,
                    hasMore: list.length >= limit
                });
                that.scrollToBottom(messages.length);
            });
        });
    },

    /** 加载更早的消息（游标分页），不打断当前阅读位置之外的逻辑。 */
    loadEarlier: function () {
        var that = this;
        var session = this.data.session;
        if (!session || !this._oldestMessageId || this.data.loadingEarlier) {
            return;
        }
        this.setData({ loadingEarlier: true });
        qa.fetchMessagesBefore(session.sessionId, this._oldestMessageId,
            qa.DEFAULT_MESSAGE_LIMIT, function (err, list) {
                if (err) {
                    that.setData({
                        loadingEarlier: false,
                        notice: qa.isAuthExpired(err) ? '' : (err.message || '更早的消息加载失败'),
                        noticeType: qa.isAuthExpired(err) ? '' : 'error'
                    });
                    return;
                }
                if (!list.length) {
                    that.setData({ loadingEarlier: false, hasMore: false });
                    return;
                }
                qa.listCollectibles(function (cerr, items) {
                    var older = qa.decorateMessages(list, items || []);
                    that._oldestMessageId = list[0].messageId;
                    that.setData({
                        messages: older.concat(that.data.messages),
                        hasMore: list.length >= qa.DEFAULT_MESSAGE_LIMIT,
                        loadingEarlier: false
                    });
                });
            });
    },

    /** 提交后先本地占位，避免用户盯着静止页面等答案。 */
    appendPending: function (question, isVoice) {
        var messages = this.data.messages.slice();
        var stamp = Date.now();
        messages.push({
            key: 'p' + stamp + '-u',
            pending: true,
            isUser: true,
            content: question,
            statusText: '',
            evidence: [],
            showEvidence: false,
            collected: 0,
            question: question,
            isVoice: !!isVoice,
            answer: ''
        });
        messages.push({
            key: 'p' + stamp + '-a',
            pending: true,
            isUser: false,
            content: '正在检索知识库…',
            statusText: '',
            evidence: [],
            showEvidence: false,
            collected: 0,
            question: question,
            isVoice: !!isVoice,
            answer: ''
        });
        this.setData({ messages: messages });
        this.scrollToBottom(messages.length);
    },

    /**
     * 用响应体就地替换「正在检索」占位，避免答完再拉整页历史。
     *
     * 后端响应已包含正文、证据、状态与 messageId，足够直接渲染；
     * 弱网下少 2~3 个往返，落库稍慢时用户也能立刻看到答案。
     */
    renderAnswer: function (question, body) {
        var messages = this.data.messages.slice();
        // 移除本轮追加的两条 pending 占位（用户 + 助手）。
        while (messages.length && messages[messages.length - 1].pending) {
            messages.pop();
        }
        var turn = qa.decorateTurn(question, body);
        messages = messages.concat(turn);
        if (!this._oldestMessageId && body && body.messageId) {
            this._oldestMessageId = body.messageId;
        }
        this.setData({ messages: messages });
        this.scrollToBottom(messages.length);
    },

    /**
     * 把本地占位气泡收尾成「失败气泡」。
     *
     * 为什么不只靠顶部提示条：提示条在会话栏下面，长对话里已被滚到屏幕外，
     * 用户看不到「重发」；而且失败时后端往往也拿不到历史，占位气泡会永久停在
     * 「正在检索知识库…」。所以这里就地改写气泡，重发入口始终跟在失败消息后面。
     *
     * 不再回填输入框：失败气泡自带「重发」，回填会让同一句话出现两个入口，
     * 用户容易点重发后再按一次发送，反而制造重复提问。
     */
    failPending: function (question, reason) {
        var messages = this.data.messages.map(function (item) {
            if (!item.pending || item.question !== question) {
                return item;
            }
            if (item.isUser) {
                // 用户自己的问题保留为正常气泡，只是不再是「发送中」。
                return Object.assign({}, item, { pending: false });
            }
            return Object.assign({}, item, {
                pending: false,
                failed: true,
                failText: reason,
                content: '本轮没有拿到回答'
            });
        });
        this.setData({
            messages: messages,
            sending: false,
            notice: '',
            noticeType: ''
        });
        this.scrollToBottom(messages.length);
    },

    /** 登录失效时直接丢弃占位气泡：request 层会跳回登录页，留个失败气泡没有意义。 */
    dropPending: function (question) {
        var messages = this.data.messages.filter(function (item) {
            return !(item.pending && item.question === question);
        });
        this.setData({ messages: messages });
    },

    toggleEvidence: function (e) {
        var index = Number(e.currentTarget.dataset.index);
        var message = this.data.messages[index];
        if (!message) {
            return;
        }
        var patch = {};
        patch['messages[' + index + '].showEvidence'] = !message.showEvidence;
        this.setData(patch);
    },

    scrollToBottom: function (length) {
        if (!length) {
            return;
        }
        var that = this;
        var target = 'msg-' + (length - 1);
        if (this.data.toView === target) {
            // 同一个 id 再次赋值不会触发滚动；而失败气泡会把最后一条撑高，
            // 这里先清空再设，保证内容变高后仍然贴底。
            this.setData({ toView: '' });
            wx.nextTick(function () {
                that.setData({ toView: target });
            });
            return;
        }
        this.setData({ toView: target });
    },

    /* ==================== 统一提问 ==================== */

    /** 文字提问入口（键盘回车）。 */
    sendClick: function () {
        this.submit(this.data.inputVal, false);
    },

    /** 热搜问题同样走统一问答，不再直接展示预置答案。 */
    tapHotQuestion: function (e) {
        var question = e.currentTarget.dataset.question;
        if (question) {
            this.submit(question, false);
        }
    },

    /**
     * 文字与语音唯一的发送逻辑。
     *
     * @param text 问题原文
     * @param isVoice 是否来自语音输入（仅作来源标记）
     */
    submit: function (text, isVoice) {
        var that = this;
        var question = (text || '').trim();
        if (!question) {
            wx.showToast({ title: '请先输入问题', icon: 'none' });
            return;
        }
        // 重复点击 / 重复回车只允许一次提交，配合 requestId 保证不会写出两条问答。
        if (this.data.sending) {
            wx.showToast({ title: '正在回答，请稍候', icon: 'none' });
            return;
        }

        this.setData({
            sending: true,
            notice: '',
            noticeType: '',
            inputVal: ''
        });
        this.appendPending(question, isVoice);

        this.ensureSession(function (session) {
            if (!session) {
                that.failPending(question, '会话创建失败，本轮问题未提交');
                return;
            }
            if (session.status === 'CLOSED') {
                that.failPending(question, '该会话已关闭，请新建会话后再提问');
                return;
            }

            qa.ask({
                question: question,
                sessionId: session.sessionId,
                requestId: qa.newRequestId(),
                isVoice: !!isVoice
            }, function (err, result) {
                if (err) {
                    if (qa.isAuthExpired(err)) {
                        that.dropPending(question);
                        that.setData({ sending: false });
                        return;
                    }
                    that.failPending(question, '网络异常，本轮问题未提交成功');
                    return;
                }
                if (!result.ok) {
                    var body = result.body || {};
                    // 失败就地收尾成气泡：气泡自带「重发」，所以不再回填输入框（避免两个入口），
                    // 也不必为了拿历史再拉一次整页消息；服务端给的结构化提示直接作为失败原因展示。
                    that.failPending(question, body.message || '本轮问答未完成');
                    return;
                }

                var desc = qa.describeResult(result.body);
                that.setData({
                    sending: false,
                    notice: desc.notice,
                    noticeType: desc.noticeType
                });
                // 先用响应体就地渲染，再静默刷新会话轮数（不再重拉整页消息）。
                that.renderAnswer(question, result.body);
                that.refreshSession(session.sessionId);
                if (isVoice) {
                    that.setData({ nowInput: 2, voiceResult: '' });
                }
            });
        });
    },

    /**
     * 失败气泡里的「重发」。
     *
     * 先移除这条失败气泡再走 submit：后端没有这条记录，留着会和重试后的新气泡重复；
     * 若再次失败，新气泡仍会自带「重发」，不会越堆越多。
     */
    retryMessage: function (e) {
        var question = e.currentTarget.dataset.question;
        // dataset 里的布尔值可能被序列化成字符串，直接 !! 会把 "false" 当成 true
        var rawVoice = e.currentTarget.dataset.voice;
        var isVoice = rawVoice === true || rawVoice === 'true';
        if (!question) {
            return;
        }
        if (this.data.sending) {
            wx.showToast({ title: '正在回答，请稍候', icon: 'none' });
            return;
        }
        var messages = this.data.messages.filter(function (item) {
            return !(item.failed && item.question === question);
        });
        this.setData({ messages: messages, notice: '', noticeType: '' });
        this.submit(question, isVoice);
    },

    /** 没有会话时自动创建一个，并把 sessionId 记到当前页状态里。 */
    ensureSession: function (callback) {
        var that = this;
        var current = this.data.session;
        if (current && current.sessionId) {
            callback(current);
            return;
        }
        qa.createSession('', function (err, session) {
            if (err || !session || !session.sessionId) {
                callback(null);
                return;
            }
            var sessions = [session].concat(that.data.sessions);
            that.setData({
                sessions: sessions,
                sessionTitles: sessions.map(qa.sessionLabel),
                currentIndex: 0,
                session: session,
                currentSessionTitle: qa.sessionLabel(session),
                loading: false
            });
            callback(session);
        });
    },

    /* ==================== 收藏 ==================== */

    doCollect: function (e) {
        var that = this;
        var index = Number(e.currentTarget.dataset.index);
        var message = this.data.messages[index];
        if (!message || message.isUser || !message.answer) {
            return;
        }
        var nextCollected = message.collected ? 0 : 1;
        qa.setCollectible(message.question, message.answer, nextCollected, function (err, ok) {
            if (err || !ok) {
                if (!qa.isAuthExpired(err)) {
                    wx.showToast({ title: '收藏操作失败，请稍后重试', icon: 'none' });
                }
                return;
            }
            var patch = {};
            patch['messages[' + index + '].collected'] = nextCollected;
            that.setData(patch);
            wx.showToast({ title: nextCollected ? '已收藏' : '已取消收藏', icon: 'none' });
        });
    },

    /* ==================== 热搜 ==================== */

    loadHotQuestions: function () {
        var that = this;
        request({
            url: baseUrl + '/hotSearch',
            method: 'POST',
            data: {},
            header: { 'Content-Type': 'application/json' },
            success: function (res) {
                var list = Array.isArray(res.data) ? res.data : [];
                if (!list.length) {
                    that.loadExampleQuestions();
                    return;
                }
                var questions = list.slice(0, 4).map(function (item) {
                    return { question: item.question || '', answer: item.reply || '' };
                });
                that.setData({ hotQuestions: questions, hotyes: 1 });
            }
        });
    },

    /**
     * 示例问题兜底：内容由后端按当前图谱实时生成，前端不写死任何问题。
     * 图谱里没有的方面不会被示例承诺，因此「示例点得动」与「系统答得出」始终一致。
     */
    loadExampleQuestions: function () {
        var that = this;
        qa.fetchExamples(4, function (err, list) {
            if (err || !list || !list.length) {
                return;
            }
            var questions = list.map(function (text) {
                return { question: text, answer: '' };
            });
            that.setData({ hotQuestions: questions, hotyes: 1 });
        });
    },

    /* ==================== 输入法切换 ==================== */

    onInput: function (e) {
        this.setData({ inputVal: e.detail.value });
    },

    inputchange: function () {
        this.setData({ nowInput: this.data.nowInput === 1 ? 2 : 1 });
    },

    resay: function () {
        this.setData({ nowInput: 2, voiceResult: '' });
    },

    /** 语音识别结果确认页的「点击发送」：与文字提问共用同一个 submit。 */
    sendVoice: function () {
        this.submit(this.data.voiceResult, true);
    },

    focus: function () {
        this.scrollToBottom(this.data.messages.length);
    },

    blur: function () {
        this.scrollToBottom(this.data.messages.length);
    },

    /* ==================== 语音识别（保持原实现） ==================== */

    setupRecorder: function () {
        var that = this;
        recorderManager.onStart(function () {
            audioStatus = 0;
            iatResult = [];
            socketSend({ status: audioStatus });
        });
        recorderManager.onError(function (res) {
            console.log('录音出错', res);
            that.setData({ shows: false });
        });
        recorderManager.onStop(function (res) {
            console.log('recorder stop', res);
            audioStatus = 2;
            socketSend({
                data: '{"data":{"status":2,"audio":"","format":"audio/L16;rate=8000","encoding":"raw"}}'
            });
        });
        recorderManager.onFrameRecorded(function (res) {
            if (!wxst) {
                return;
            }
            var int16Arr = new Int8Array(res.frameBuffer);
            var base64 = wx.arrayBufferToBase64(int16Arr);
            if (audioStatus === 0) {
                audioStatus = 1;
                socketSend({
                    data: '{"common":{"app_id":"' + XUNFEI_APP_ID + '"},"business":{"language":"zh_cn","domain":"iat","accent":"mandarin","dwa":"wpgs","vad_eos":1000},"data":{"status":0,"format":"audio/L16;rate=8000","encoding":"raw","audio":"' + base64 + '"}}'
                });
            } else if (audioStatus === 1) {
                socketSend({
                    data: '{"data":{"status":1,"format":"audio/L16;rate=8000","encoding":"raw","audio":"' + base64 + '"}}'
                });
            }
        });
    },

    setupSocketHandlers: function () {
        var that = this;
        wx.onSocketOpen(function () {
            console.log('语音识别连接已打开');
        });
        wx.onSocketError(function (err) {
            console.log('websocket 连接失败', err);
            wx.showToast({ title: 'websocket连接失败', icon: 'none', duration: 2000 });
        });
        wx.onSocketMessage(function (res) {
            // 识别结果是外部数据：JSON 损坏或字段缺失都不能让页面崩掉。
            var data;
            try {
                data = JSON.parse(res.data);
            } catch (e) {
                console.log('语音识别返回非 JSON', e);
                return;
            }
            if (!data || data.code !== 0) {
                console.log('语音识别错误 ' + (data && data.code) + ', ' + (data && data.message));
                return;
            }
            var payload = data.data || {};
            if (payload.status === 2 && wxst) {
                // 全部返回完毕，关闭连接释放资源。
                wxst.close();
            }
            var result = payload.result;
            if (!result || !result.ws) {
                // 只有状态帧（如 status=2）没有结果分片，属于正常结束。
                return;
            }
            iatResult[result.sn] = result;
            if (result.pgs === 'rpl' && Array.isArray(result.rg)) {
                result.rg.forEach(function (i) {
                    iatResult[i] = null;
                });
            }
            var str = '';
            iatResult.forEach(function (i) {
                if (i != null && Array.isArray(i.ws)) {
                    i.ws.forEach(function (j) {
                        (j.cw || []).forEach(function (k) {
                            str += k.w;
                        });
                    });
                }
            });
            that.setData({ searchKey: str });
        });
        wx.onSocketClose(function () {
            try {
                recorderManager.stop();
            } catch (e) {
                console.log('停止录音失败', e);
            }
            wxst = null;
            var str = (that.data.searchKey || '').replace(/\s*/g, '');
            that.setData({ shows: false, voiceResult: str });
            console.log('语音识别连接已关闭');
        });
    },

    start_say: function () {
        var that = this;
        wx.getSetting({
            success: function (res) {
                if (!res.authSetting['scope.record']) {
                    wx.showModal({
                        title: '微信授权',
                        content: '您当前未开启语音权限，请在右上角设置(···)中开启“录音功能”',
                        showCancel: false
                    });
                    return;
                }
                wx.authorize({
                    scope: 'scope.record',
                    success: function () {
                        request({
                            url: baseUrl + '/url',
                            method: 'GET',
                            header: { 'content-type': 'application/json' },
                            success: function (urlRes) {
                                if (urlRes.statusCode !== 200 || !urlRes.data) {
                                    // 未配置讯飞密钥时 /url 返回 503：必须明确告知「功能不可用」，
                                    // 而不是丢一句「鉴权失败」让用户以为再点一次就能用。
                                    var unconfigured = urlRes.statusCode === 503;
                                    wx.showToast({
                                        title: unconfigured
                                            ? '语音功能未配置，请使用文字提问'
                                            : '语音服务暂不可用，请使用文字提问',
                                        icon: 'none',
                                        duration: 3000
                                    });
                                    if (unconfigured) {
                                        // 退回键盘输入，避免停留在点了没反应的语音页。
                                        that.setData({ nowInput: 1 });
                                    }
                                    return;
                                }
                                wxst = wx.connectSocket({
                                    url: urlRes.data,
                                    method: 'GET',
                                    header: { 'content-type': 'application/json' },
                                    success: function () {
                                        that.setData({ shows: true });
                                        recorderManager.start(searchoptions);
                                    }
                                });
                            },
                            fail: function () {
                                wx.showToast({
                                    title: '语音服务连接失败，请检查网络后重试',
                                    icon: 'none',
                                    duration: 3000
                                });
                            }
                        });
                    },
                    fail: function () {
                        wx.showModal({
                            title: '提示',
                            content: '您未授权录音，功能将无法使用',
                            showCancel: true,
                            confirmText: '授权',
                            confirmColor: '#52a2d8',
                            success: function (modalRes) {
                                if (modalRes.confirm) {
                                    wx.openSetting({
                                        success: function (settingRes) {
                                            if (!settingRes.authSetting['scope.record']) {
                                                wx.showModal({
                                                    title: '提示',
                                                    content: '您未授权录音，功能将无法使用',
                                                    showCancel: false
                                                });
                                            }
                                        }
                                    });
                                }
                            }
                        });
                    }
                });
            }
        });
    },

    end_say: function () {
        try {
            recorderManager.stop();
        } catch (e) {
            console.log('停止录音失败', e);
        }
        this.setData({ shows: false, nowInput: 3 });
    }
});
