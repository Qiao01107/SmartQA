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
  // 说明：原「多轮智能问答」独立入口已取消。
  // 智能问答能力并入 tabBar「对话」页（pages/home），本页不再跳转到独立聊天页。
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