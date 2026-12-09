/**
 * 统一问答服务（M8 修正版）。
 *
 * 背景：多轮智能问答原本被实现成一个独立聊天页（pages/chat/chat），
 * 与原有问答首页并列。这是集成方式上的偏差——智能问答应当是对原问答能力的增强。
 * 本模块把会话与问答的通用逻辑集中到一处，首页（pages/home）与历史页复用同一份实现，
 * 避免同一套逻辑被复制到两个页面后各自漂移。
 *
 * 统一契约：
 * - 提问只走 POST /qa/ask，请求体 {question, sessionId, requestId, isVoice}；
 * - 身份只走 JWT（utils/request.js 自动附带 Authorization），请求体里的 phone 仅作声明值；
 * - 不再调用 /add_chatting：会话消息由后端在 /qa/ask 内一次写入，前端重复写会造成双份记录；
 * - 旧 /apart 接口保持不动，仅由旧版本页面使用，本模块不涉及。
 */
const { baseUrl } = require('./config.js');
const { request } = require('./request.js');

const DEFAULT_MESSAGE_LIMIT = 50;

/** 生成本轮幂等键：同一次提交重复到达时后端只处理一次，不会写出两份问答。 */
function newRequestId() {
    return 'mp-' + Date.now() + '-' + Math.floor(Math.random() * 1000000);
}

/** 会话展示名：空标题统一显示为「未命名会话」，避免 picker 出现空白项。 */
function sessionTitle(session) {
    if (!session) {
        return '未命名会话';
    }
    var name = (session.title || '').trim();
    return name || '未命名会话';
}

/** picker 里的会话标签，带关闭状态后缀。 */
function sessionLabel(session) {
    return sessionTitle(session) + (session.status === 'CLOSED' ? '（已关闭）' : '');
}

/** 收藏匹配键：后端收藏以「问题 + 回答」为唯一标识，这里保持一致。 */
function collectKey(question, answer) {
    return (question || '') + '\u0001' + (answer || '');
}

/** 需求文档五态的界面文案（NORMAL 还需按 modelMode 再区分，单独处理）。 */
var RESULT_TEXT = {
    DIRECT: '知识库直接回答',
    FALLBACK: '已降级：模型生成不可用，以下为知识库原文',
    INSUFFICIENT: '证据不足，已拒答',
    ERROR: '处理失败'
};

/**
 * 证据不足的界面文案。
 *
 * 问具体人员时后端已改为按「问题所问方面」判定（不再单独产出人员拒答码），
 * 但历史消息里仍可能存有 IDENTITY_UNCONFIRMED，这里保留对应文案，避免旧记录显示错。
 */
function insufficientText(item) {
    if (item && item.errorCode === 'IDENTITY_UNCONFIRMED') {
        return '无法确认具体人员身份，已拒答';
    }
    // 后端会给出动态说明（已收录哪些方面 / 可以怎么问），提示条优先展示它；
    // 气泡只保留一句短标签，避免同屏两段长文案重复。
    return '知识库中未找到可支撑该问题的依据';
}

/**
 * 把后端消息翻译成一句用户能看懂的状态说明。
 * 不直接把 SUCCESS / INSUFFICIENT 之类的枚举抛到界面上。
 *
 * 以 resultType 为准：它是需求文档定义的五态权威字段（NORMAL / DIRECT /
 * FALLBACK / INSUFFICIENT / ERROR）。status 只有三值、answerMode 是回答产生方式，
 * 用它们拼五态属于二次推断，后端一旦调整组合就会显示错。
 */
function statusText(item) {
    if (!item || item.role !== 'ASSISTANT') {
        return '';
    }
    switch (item.resultType) {
        case 'NORMAL':
            // 模拟模型必须标出来，否则会被当成真实大模型产出。
            return item.modelMode === 'MOCK' ? '基于证据生成（模拟模型）' : '基于证据生成';
        case 'DIRECT':
            return RESULT_TEXT.DIRECT;
        case 'FALLBACK':
            return RESULT_TEXT.FALLBACK;
        case 'INSUFFICIENT':
            // 后端会给出动态说明（已收录哪些方面 / 可以怎么问），提示条优先展示它；
            // 气泡只保留一句短标签，避免同屏两段长文案重复。
            return insufficientText(item);
        case 'ERROR':
            return errorText(item);
        default:
            // resultType 缺失（旧数据、旧接口）时退回原判定，避免历史记录全显示「处理失败」。
            return legacyStatusText(item);
    }
}

/** ERROR 是笼统状态，按稳定错误码补出可诊断的原因。 */
function errorText(item) {
    if (item.errorCode === 'LLM_DISABLED') {
        return '已检索到证据，但模型生成未启用';
    }
    if (item.errorCode === 'LLM_CALL_FAILED') {
        return '模型调用失败';
    }
    if (item.errorCode === 'LLM_OUTPUT_REJECTED') {
        return '生成结果未通过真实性校验，已拒绝';
    }
    return item.message || RESULT_TEXT.ERROR;
}

/** 兼容路径：resultType 缺失时按 status / answerMode / degraded 推断（旧逻辑，保持原样）。 */
function legacyStatusText(item) {
    if (item.status === 'SUCCESS') {
        if (item.degraded) {
            return RESULT_TEXT.FALLBACK;
        }
        if (item.answerMode === 'DIRECT') {
            return RESULT_TEXT.DIRECT;
        }
        if (item.answerMode === 'GENERATED') {
            return item.modelMode === 'MOCK' ? '基于证据生成（模拟模型）' : '基于证据生成';
        }
        return '已回答';
    }
    if (item.status === 'INSUFFICIENT') {
        return insufficientText(item);
    }
    return errorText(item);
}

/**
 * 把一轮问答的响应翻译成顶部提示条内容。
 *
 * <p>与 statusText 同源判定（都以 resultType 为准），并且**只补气泡里没有的信息**：
 * 气泡负责「这一轮是什么结果」，提示条负责「为什么 / 要不要重试」。两者各说一遍同一句话
 * 会让同一条消息上出现两处同义提示，也会在 status 与 resultType 组合变化时互相矛盾。
 *
 * <p>因此这里不再硬编码降级文案——FALLBACK 的结论已由气泡表达（「已降级：…知识库原文」）。
 * 后端的 FALLBACK message 固定为「模型生成不可用（原因），已回退为知识库原文，未做任何推断」，
 * 与气泡同义，同样不再重复；其中的具体原因属于诊断信息，留在 degradedSources 字段里排查用。
 */
function describeResult(body) {
    body = body || {};
    if (body.resultType) {
        var type = body.resultType;
        var reason = body.message || '';
        if (type === 'ERROR' && reason) {
            return { notice: reason, noticeType: 'error' };
        }
        if (type === 'INSUFFICIENT' && reason) {
            return { notice: reason, noticeType: 'warn' };
        }
        // NORMAL / DIRECT / FALLBACK：气泡已完整表达结果，不再叠加提示条。
        return { notice: '', noticeType: '' };
    }
    // 兼容路径：旧响应没有 resultType 字段时，退回按 status / degraded 判定。
    if (body.degraded) {
        return {
            notice: body.message || '模型生成暂不可用，已回退为知识库原文（未做推断）',
            noticeType: 'warn'
        };
    }
    if (body.status === 'INSUFFICIENT') {
        return {
            notice: body.message || '知识库中没有可以支撑该问题的依据',
            noticeType: 'warn'
        };
    }
    if (body.status === 'ERROR') {
        return {
            notice: body.message || '本轮问答未完成',
            noticeType: 'error'
        };
    }
    return { notice: '', noticeType: '' };
}

/**
 * 消息视图模型。
 *
 * 一条助手消息同时携带它对应的「问题」，因为收藏接口是按 (question, reply) 定位的，
 * 而会话接口返回的助手消息本身不含提问原文。
 */
function decorateMessages(list, collectibles) {
    var owned = {};
    (collectibles || []).forEach(function (item) {
        owned[collectKey(item.question, item.reply)] = true;
    });

    var messages = [];
    var lastQuestion = '';
    (list || []).forEach(function (item) {
        var isUser = item.role === 'USER';
        var questionText = isUser ? (item.originalQuestion || '') : lastQuestion;
        if (isUser) {
            lastQuestion = item.originalQuestion || '';
        }
        var answerText = isUser ? '' : (item.answer || (item.status === 'ERROR' ? (item.message || '') : ''));
        messages.push({
            // 列表渲染用的稳定 key：服务端消息用 messageId，缺失时退回序号。
            key: item.messageId ? 'm' + item.messageId : 'i' + messages.length,
            messageId: item.messageId,
            isUser: isUser,
            content: isUser ? questionText : answerText,
            resolvedQuestion: item.resolvedQuestion || '',
            // 指代改写记录在「用户消息」上（后端只给 USER 行写 rewriteApplied）。
            rewriteApplied: isUser && !!item.rewriteApplied,
            statusText: isUser ? '' : statusText(item),
            evidence: isUser ? [] : (item.evidence || []),
            showEvidence: false,
            question: questionText,
            answer: answerText,
            collected: !isUser && owned[collectKey(questionText, answerText)] ? 1 : 0
        });
    });
    return messages;
}

/**
 * 用 /qa/ask 的响应体就地构造一轮消息，避免「答完再拉整页历史」造成弱网下的长时间空白。
 *
 * 后端响应已包含 answer / evidence / messageId / status，足够直接渲染；
 * 页面随后可静默刷新会话轮数，不必重拉消息列表。
 */
function decorateTurn(question, body) {
    body = body || {};
    return decorateMessages([
        { role: 'USER', originalQuestion: question },
        {
            role: 'ASSISTANT',
            messageId: body.messageId,
            answer: body.answer,
            status: body.status,
            errorCode: body.errorCode,
            answerMode: body.answerMode,
            modelMode: body.modelMode,
            degraded: !!body.degraded,
            message: body.message,
            evidence: body.evidence || []
        }
    ], []);
}

/** 统一处理错误：401 已由请求封装清理登录态并跳转，页面不再叠加误导性提示。 */
function isAuthExpired(err) {
    return !!(err && err.authExpired);
}

/** wx.request 对 4xx/5xx 也走 success，必须显式判断，否则服务端故障会被当成空数据。 */
function isSuccess(res) {
    return !!res && res.statusCode >= 200 && res.statusCode < 300;
}

function httpError(res) {
    var data = (res && res.data) || {};
    return {
        statusCode: res && res.statusCode,
        authExpired: res && res.statusCode === 401,
        message: data.message || ('请求失败（HTTP ' + (res && res.statusCode) + '）')
    };
}

/**
 * 会话列表；没有会话时返回空数组，不隐式创建。
 *
 * @param limit    条数（默认 20，后端上限 100）
 * @param offset   偏移（默认 0）
 * @param callback (err, sessions)
 */
function listSessions(limit, offset, callback) {
    if (typeof offset === 'function') {
        callback = offset;
        offset = 0;
    }
    request({
        url: baseUrl + '/qa/session?limit=' + (limit || 20) + '&offset=' + (offset || 0),
        method: 'GET',
        success: function (res) {
            if (!isSuccess(res)) {
                callback(httpError(res));
                return;
            }
            callback(null, Array.isArray(res.data) ? res.data : []);
        },
        fail: function (res) {
            callback({ statusCode: res && res.statusCode, authExpired: res && res.statusCode === 401 });
        }
    });
}

/** 创建会话。 */
function createSession(title, callback) {
    request({
        url: baseUrl + '/qa/session',
        method: 'POST',
        data: { title: title || '' },
        success: function (res) {
            if (!isSuccess(res)) {
                callback(httpError(res));
                return;
            }
            if (!res.data || !res.data.sessionId) {
                callback({ message: '创建会话失败' });
                return;
            }
            callback(null, res.data);
        },
        fail: function (res) {
            callback({ statusCode: res && res.statusCode, authExpired: res && res.statusCode === 401 });
        }
    });
}

/** 会话详情（轮数、上下文代次、状态）。 */
function fetchSession(sessionId, callback) {
    request({
        url: baseUrl + '/qa/session/' + sessionId,
        method: 'GET',
        success: function (res) {
            if (!isSuccess(res)) {
                callback(httpError(res));
                return;
            }
            callback(null, res.data || null);
        },
        fail: function (res) {
            callback({ statusCode: res && res.statusCode, authExpired: res && res.statusCode === 401 });
        }
    });
}

/** 历史消息（含证据）。重置或关闭后仍可查询。 */
function fetchMessages(sessionId, limit, callback) {
    request({
        url: baseUrl + '/qa/session/' + sessionId + '/messages?limit=' + (limit || DEFAULT_MESSAGE_LIMIT),
        method: 'GET',
        success: function (res) {
            if (!isSuccess(res)) {
                callback(httpError(res));
                return;
            }
            callback(null, Array.isArray(res.data) ? res.data : []);
        },
        fail: function (res) {
            callback({ statusCode: res && res.statusCode, authExpired: res && res.statusCode === 401 });
        }
    });
}

/**
 * 加载更早的消息（游标分页）。
 *
 * @param beforeMessageId 当前最早一条消息的 messageId
 */
function fetchMessagesBefore(sessionId, beforeMessageId, limit, callback) {
    request({
        url: baseUrl + '/qa/session/' + sessionId + '/messages?limit='
            + (limit || DEFAULT_MESSAGE_LIMIT) + '&beforeMessageId=' + beforeMessageId,
        method: 'GET',
        success: function (res) {
            if (!isSuccess(res)) {
                callback(httpError(res));
                return;
            }
            callback(null, Array.isArray(res.data) ? res.data : []);
        },
        fail: function (res) {
            callback({ statusCode: res && res.statusCode, authExpired: res && res.statusCode === 401 });
        }
    });
}

/**
 * 统一问答。
 *
 * @param payload {question, sessionId, requestId, isVoice}
 * @param callback (err, result) => result = {ok, body, statusCode}
 */
function ask(payload, callback) {
    var body = payload || {};
    request({
        url: baseUrl + '/qa/ask',
        method: 'POST',
        data: {
            question: body.question,
            sessionId: body.sessionId,
            requestId: body.requestId || newRequestId(),
            isVoice: !!body.isVoice
        },
        success: function (res) {
            var data = res.data || {};
            var code = typeof data.code === 'number' ? data.code : res.statusCode;
            callback(null, {
                ok: res.statusCode >= 200 && res.statusCode < 300 && (!code || code < 400),
                body: data,
                statusCode: res.statusCode
            });
        },
        fail: function (res) {
            callback({ statusCode: res && res.statusCode, authExpired: res && res.statusCode === 401 });
        }
    });
}

/** 重置上下文：历史保留，后续轮次不再引用旧对话。 */
function resetContext(sessionId, callback) {
    request({
        url: baseUrl + '/qa/session/' + sessionId + '/reset',
        method: 'POST',
        data: {},
        success: function (res) {
            if (!isSuccess(res)) {
                callback(httpError(res));
                return;
            }
            callback(null, res.data || null);
        },
        fail: function (res) {
            callback({ statusCode: res && res.statusCode, authExpired: res && res.statusCode === 401 });
        }
    });
}

/** 关闭会话：之后不能再提问，历史仍可查看。 */
function closeSession(sessionId, callback) {
    request({
        url: baseUrl + '/qa/session/' + sessionId + '/close',
        method: 'POST',
        data: {},
        success: function (res) {
            if (!isSuccess(res)) {
                callback(httpError(res));
                return;
            }
            callback(null, res.data || null);
        },
        fail: function (res) {
            callback({ statusCode: res && res.statusCode, authExpired: res && res.statusCode === 401 });
        }
    });
}

/**
 * 示例问题：后端按图谱当前内容实时生成，前端不维护任何写死的示例。
 * 取不到时返回空数组，由页面决定是否回落，不影响问答主流程。
 */
function fetchExamples(limit, callback) {
    if (typeof limit === 'function') {
        callback = limit;
        limit = 4;
    }
    request({
        url: baseUrl + '/qa/examples?limit=' + (limit || 4),
        method: 'GET',
        success: function (res) {
            if (!isSuccess(res)) {
                callback(null, []);
                return;
            }
            callback(null, Array.isArray(res.data) ? res.data : []);
        },
        fail: function () {
            callback(null, []);
        }
    });
}

/**
 * 当前用户的收藏列表。
 * 一次取回后本地比对，避免逐条消息调用 /get_collectible（几十条消息会打几十个请求）。
 */
function listCollectibles(callback) {
    var app = getApp();
    request({
        url: baseUrl + '/collectible',
        method: 'POST',
        data: { phone: (app && app.globalData && app.globalData.phone) || '' },
        success: function (res) {
            callback(null, Array.isArray(res.data) ? res.data : []);
        },
        fail: function () {
            // 收藏状态只是装饰信息，取不到不影响问答主流程。
            callback(null, []);
        }
    });
}

/** 收藏 / 取消收藏。collected 为目标状态，避免「先查再改」产生两次往返。 */
function setCollectible(question, answer, collected, callback) {
    var app = getApp();
    request({
        url: baseUrl + (collected ? '/add_collectible' : '/remove_collectible'),
        method: 'POST',
        data: {
            phone: (app && app.globalData && app.globalData.phone) || '',
            question: question,
            reply: answer
        },
        success: function (res) {
            callback(null, res.data === true);
        },
        fail: function (res) {
            callback({ statusCode: res && res.statusCode, authExpired: res && res.statusCode === 401 });
        }
    });
}

module.exports = {
    DEFAULT_MESSAGE_LIMIT,
    newRequestId,
    sessionTitle,
    sessionLabel,
    statusText,
    describeResult,
    decorateMessages,
    decorateTurn,
    isAuthExpired,
    listSessions,
    createSession,
    fetchSession,
    fetchMessages,
    fetchMessagesBefore,
    ask,
    resetContext,
    closeSession,
    fetchExamples,
    listCollectibles,
    setCollectible
};
