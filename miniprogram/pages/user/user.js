// pages/user/my/my.js
const app = getApp()
Page({

  /**
   * 页面的初始数据
   */
  data: {

    userId: app.globalData.userId,
    userAccount: app.globalData.userAccount,
    userName: '',
    userIdentity: 1,
    userGender: 'm',
  },

  /**
   * 生命周期函数--监听页面加载
   */
  onLoad: function (options) {

  },

  openPage: function () {
    wx.navigateTo({
      url: '../history/history',
    })
  },
  // 多轮会话问答（M8）：独立页面，复用统一请求封装与 JWT，不影响原有的单轮首页。
  openChat: function () {
    wx.navigateTo({
      url: '../chat/chat',
    })
  },
  openPage2: function () {
    wx.navigateTo({
      url: '../collection/collection',
    })
  },
  openPage3: function () {
    wx.navigateTo({
      url: '../changepw/changepw',
    })
  },
  openPage4: function () {
    wx.navigateTo({
      url: '../feedback/feedback',
    })
  },
  out: function () {
    const { logout } = require('../../utils/request.js');
    // 先让后端吊销令牌，再清理本地登录态并回到登录页。
    logout(function () {
      getApp().globalData.phone = null;
      getApp().globalData.userInfo = null;
      wx.reLaunch({
        url: '../login/login',
      })
    })
},
  /**
   * 生命周期函数--监听页面初次渲染完成
   */
  onReady: function () {

  },

  /**
   * 生命周期函数--监听页面显示
   */
  onShow: function () {

  },

  /**
   * 生命周期函数--监听页面隐藏
   */
  onHide: function () {

  },

  /**
   * 生命周期函数--监听页面卸载
   */
  onUnload: function () {

  },

  /**
   * 页面相关事件处理函数--监听用户下拉动作
   */
  onPullDownRefresh: function () {

  },

  /**
   * 页面上拉触底事件的处理函数
   */
  onReachBottom: function () {

  },

  /**
   * 用户点击右上角分享
   */
  onShareAppMessage: function () {

  }
})