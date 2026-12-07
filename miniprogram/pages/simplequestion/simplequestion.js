// pages/question/simple/simplequestion.js
// 单条记录详情页。
// 现在只用于展示「旧版单轮搜索历史」中的问题原文——旧表只存了问题，
// 因此这里不再接收重新生成的答案，也不再调用问答接口去「补一个」回答。
Page({

  data: {
    question: '',
    answer: '',
    hasAnswer: false
  },

  onLoad: function (options) {
    var question = '';
    var answer = '';
    try {
      question = options && options.question ? decodeURIComponent(options.question) : '';
    } catch (e) {
      question = (options && options.question) || '';
    }
    try {
      answer = options && options.answer ? decodeURIComponent(options.answer) : '';
    } catch (e) {
      answer = (options && options.answer) || '';
    }
    this.setData({
      question: question,
      answer: answer,
      hasAnswer: !!answer
    });
  }
});
