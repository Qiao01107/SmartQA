/**
 * 小程序 API 基地址配置。
 *
 * 本地调试：
 * - 微信开发者工具：DEVTOOLS_BASE_URL
 * - 真机调试：DEVICE_BASE_URL（改成电脑局域网 IP，手机与电脑同一网络）
 *
 * 发布：
 * - 在微信小程序后台配置 HTTPS 合法域名后，把 PRODUCTION_BASE_URL 填成该域名。
 * - 未配置生产域名时，release 版本不会回退到原作者域名。
 */
const DEVTOOLS_BASE_URL = 'http://127.0.0.1:8081';
const DEVICE_BASE_URL = 'http://192.168.1.100:8081';
const PRODUCTION_BASE_URL = '';

/**
 * 讯飞语音听写的 app_id。
 *
 * 注意：它只是客户端应用标识，不是密钥；真正的鉴权由后端 /url 签发的 wss 地址完成。
 * 放在配置里是为了避免散落在页面代码中，后续如需完全下放到后端，可直接删除此常量。
 */
const XUNFEI_APP_ID = 'f78aa034';

function resolveBaseUrl() {
    let platform = '';
    let envVersion = 'develop';
    try {
        platform = wx.getSystemInfoSync().platform;
    } catch (e) {
        platform = '';
    }
    try {
        const account = wx.getAccountInfoSync ? wx.getAccountInfoSync() : null;
        if (account && account.miniProgram && account.miniProgram.envVersion) {
            envVersion = account.miniProgram.envVersion;
        }
    } catch (e) {
        envVersion = 'develop';
    }

    if (envVersion === 'release') {
        return PRODUCTION_BASE_URL;
    }
    if (envVersion === 'trial') {
        return DEVICE_BASE_URL;
    }
    return platform === 'devtools' ? DEVTOOLS_BASE_URL : DEVICE_BASE_URL;
}

const baseUrl = resolveBaseUrl();

// release 版本未配置生产域名时，请求会变成相对路径并直接失败。
// 这里显式提示，避免「发布后一片空白、控制台只有 wx.request:fail」的静默故障。
if (!baseUrl && typeof wx !== 'undefined' && wx.showModal) {
    setTimeout(function () {
        wx.showModal({
            title: '未配置服务地址',
            content: '当前为正式版但未填写 PRODUCTION_BASE_URL，接口请求将无法发出。请在 utils/config.js 中配置已备案的 HTTPS 域名。',
            showCancel: false
        });
    }, 0);
}

module.exports = {
    baseUrl,
    DEVTOOLS_BASE_URL,
    DEVICE_BASE_URL,
    PRODUCTION_BASE_URL,
    XUNFEI_APP_ID
};
