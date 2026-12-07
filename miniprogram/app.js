// app.js
App({
  globalData: {
    userInfo: null,
    phone: null,
    msgListd: [],
    // 历史页 → 「对话」页的会话定位：tabBar 页面不能带参数，用一个一次性字段传递。
    pendingSessionId: null
  },
  onLaunch() {
    
    // 展示本地存储能力
    const logs = wx.getStorageSync('logs') || []
    logs.unshift(Date.now())
    wx.setStorageSync('logs', logs)

    // 登录
    wx.login({
      success: res => {
        // 发送 res.code 到后台换取 openId, sessionKey, unionId
      }
    })
  },

})
