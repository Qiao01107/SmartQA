package com.example.springboot.service;

import com.hankcs.hanlp.HanLP;
import com.hankcs.hanlp.seg.common.Term;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 中文分词与模糊词替换的唯一实现。
 *
 * <p>历史实现把这段逻辑写在 {@link WeChatReplyService#getApart(String)} 里，
 * 统一问答链路如果直接复制一份，就会出现两套同义词表、两处行为不一致。
 * 因此这里把它抽成独立组件，旧方法改为委托调用，<b>对外签名和行为保持不变</b>。
 *
 * <p>只做分词，不访问数据库、不访问图谱、不打日志污染业务语义。
 */
@Service
public class TokenizerService {

  private static final Logger log = LoggerFactory.getLogger(TokenizerService.class);

  private final String fuzzyWordsPath;

  public TokenizerService(
      @Value("${HANLP_FUZZY_WORDS:hanlp-data/fuzzyWords.txt}") String fuzzyWordsPath) {
    this.fuzzyWordsPath = fuzzyWordsPath;
  }

  /**
   * 分词并做同义词替换。
   *
   * @param text 待分词文本
   * @return 词数组；任何情况下都不返回 null
   * @throws IllegalStateException HanLP 词典/模型不可用
   */
  public String[] segment(String text) {
    String source = text == null ? "" : text;
    List<Term> termList;
    try {
      // 使用 HanLP 标准分词（portable 版内置词典，不依赖感知机大模型）。
      termList = HanLP.segment(source);
    } catch (Throwable e) {
      // HanLP 词典/模型缺失时给出明确提示，而不是让调用方看到晦涩的初始化错误。
      throw new IllegalStateException(
          "HanLP 分词不可用：请检查 backend/src/main/resources/hanlp.properties 的 root "
              + "以及 hanlp-data 目录是否完整（可用 HANLP_ROOT 覆盖）。", e);
    }
    Object[] terms = termList.toArray(new Term[0]);
    String[] array = new String[terms.length];
    for (int i = 0; i < terms.length; i++) {
      array[i] = terms[i].toString();
      int slash = array[i].indexOf('/');
      array[i] = slash < 0 ? array[i] : array[i].substring(0, slash);
    }
    return fuzzyWords(array, array.length);
  }

  /** 读取模糊词文件；文件缺失时返回空列表（保持原有「静默跳过」语义）。 */
  public List<String> getFuzzyWords() {
    List<String> list = new LinkedList<>();
    File file = new File(fuzzyWordsPath);
    if (!file.isAbsolute()) {
      file = file.getAbsoluteFile();
    }
    if (!file.isFile()) {
      log.warn("[HanLP] 未找到模糊词文件（{}）；本次问答将跳过模糊词替换。"
          + "请参考 backend/hanlp-data/README.md 准备数据，或通过 HANLP_FUZZY_WORDS 指定路径。",
          file.getAbsolutePath());
      return list;
    }
    try (BufferedReader in = new BufferedReader(
        new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
      String line;
      while ((line = in.readLine()) != null) {
        if (!line.trim().isEmpty()) {
          list.add(line);
        }
      }
    } catch (IOException e) {
      // 只记录路径与异常类型，不输出文件内容，避免误把业务数据写进日志。
      log.warn("[HanLP] 读取模糊词文件失败：{}（{}）", file.getAbsolutePath(),
          e.getClass().getSimpleName());
    }
    return list;
  }

  /** 按模糊词文件做同义词替换（原地修改并返回同一数组）。 */
  public String[] fuzzyWords(String[] str, int num) {
    if (str == null) {
      return new String[0];
    }
    int length = Math.min(num, str.length);
    for (String s : getFuzzyWords()) {
      String[] strings = s.split(" ");
      for (int j = 0; j < strings.length - 1; j++) {
        for (int k = 0; k < length; k++) {
          if (strings[j].equals(str[k])) {
            str[k] = strings[strings.length - 1];
            break;
          }
        }
      }
    }
    return str;
  }
}
