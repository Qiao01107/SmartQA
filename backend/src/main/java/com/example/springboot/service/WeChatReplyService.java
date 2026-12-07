package com.example.springboot.service;

import static org.neo4j.driver.Values.parameters;

import com.example.springboot.dao.WeChatReplyMapper;
import com.example.springboot.entity.Question;
import com.example.springboot.entity.QuestionTemplate;
import com.example.springboot.entity.SearchTime;
import com.example.springboot.tools.HotQuestion;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Set;

import org.neo4j.driver.Driver;
import org.neo4j.driver.Record;
import org.neo4j.driver.Session;
import org.neo4j.driver.Result;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class WeChatReplyService {

  private static final Logger log = LoggerFactory.getLogger(WeChatReplyService.class);

  /** 传统问答的唯一兜底文案。它同时是 addSearch 判定「本轮没有答案」的依据，不得随意改字。 */
  public static final String NO_ANSWER = "抱歉，暂无解答";

  private final WeChatReplyMapper weChatReplyMapper;
  private final Driver driver;
  private final TokenizerService tokenizerService;

  @Autowired
  public WeChatReplyService(WeChatReplyMapper weChatReplyMapper, Driver driver,
      TokenizerService tokenizerService) {
    this.weChatReplyMapper = weChatReplyMapper;
    this.driver = driver;
    this.tokenizerService = tokenizerService;
  }

  public void addSearch(String question, String answer) {
    // 空问题写不进 search_time（question 为 NOT NULL），空答案也不该被记成热搜；
    // 原实现在 answer 为 null 时直接 answer.equals(...) 抛 NPE → 500。
    if (question == null || question.trim().isEmpty()) {
      return;
    }
    if (answer == null || answer.trim().isEmpty() || NO_ANSWER.equals(answer)) {
      return;
    }
    Date date = new Date();
    SimpleDateFormat df = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
    String str = df.format(date);
    weChatReplyMapper.addSearch(question, str, answer);
  }

  /**
   * 分词并做同义词替换。
   *
   * <p>实现已抽取到 {@link TokenizerService}，这里保留原方法签名并委托调用，
   * 使旧调用方（{@code similar()}、{@code apart()}）行为完全不变。
   */
  public String[] getApart(String str) {
    return tokenizerService.segment(str);
  }

  // 问答
  public String apart(String text) {
    int z = 0;
    String[] array = getApart(text);
    for (String s : array) {
      if (s.equals("是不是") || s.equals("吗")) {
        z = 1;
        break;
      }
    }

    // 图谱分支整体隔离：Neo4j 不可用或任一查询抛错时不再中断整轮问答，
    // 而是当作「图谱本轮无结果」继续走 FAQ / 模板兜底（原实现会直接 500）。
    List<Integer> list = null;
    String queResult = null;
    String queOneResult = null;
    String interrogativeResult = null;
    try {
      list = countNum(array, array.length);
      // 三个查询各执行一次，结果复用；原实现先判空调一遍、再取值调一遍，同样的查询跑了两遍。
      queResult = que(array, array.length);
      queOneResult = queOne(array, array.length);
      interrogativeResult = interrogativeQue(array, array.length);
    } catch (RuntimeException e) {
      log.warn("[传统问答] 图谱检索失败，本轮跳过图谱分支并继续使用 FAQ/模板：{}",
          e.getClass().getSimpleName());
      list = null;
      queResult = null;
      queOneResult = null;
      interrogativeResult = null;
    }

    boolean graphHit = list != null
        && (queResult != null || queOneResult != null || interrogativeResult != null);
    if (!graphHit) {
      String faqAnswer = queTwo(text);
      if (faqAnswer != null) {
        return faqAnswer;
      }
      // 模板匹配只执行一次（原实现判空一次、取值一次，全表扫描翻倍）。
      String templateAnswer = queThree(array);
      if (templateAnswer != null) {
        return templateAnswer;
      }
      return NO_ANSWER;
    }
    if (z == 1) {
      // 原实现在这里可能返回 null，Controller 再拿 null 去 addSearch 会 NPE。
      return interrogativeResult == null ? NO_ANSWER : interrogativeResult;
    }
    if (list.get(1) == 1) {
      return queOneResult == null ? NO_ANSWER : queOneResult;
    } else if (list.get(1) > 1) {
      return queResult == null ? NO_ANSWER : queResult;
    }
    return NO_ANSWER;
  }

  /** 读取模糊词；已抽取到 {@link TokenizerService}，此处仅委托以保持旧调用可用。 */
  public List<String> getFuzzyWords() {
    return tokenizerService.getFuzzyWords();
  }

  /** 模糊词替换；已抽取到 {@link TokenizerService}，此处仅委托以保持旧调用可用。 */
  public String[] fuzzyWords(String[] str, int num) {
    return tokenizerService.fuzzyWords(str, num);
  }

  public List<Integer> countNum(String[] str, int num) {
    try (Session session = driver.session()) {
      int entity = 0;
      int textRelation = 0;
      int neo4jRelation = 0;
      for (int i = 0; i < num; i++) {
        Result result = session.run(
            "MATCH (a) WHERE a.name = $name " + " RETURN a.name AS name",
            parameters("name", str[i]));
        if (result.hasNext()) {
          entity++;
          for (int j = i + 1; j < num; j++) {
            Result result1 = session.run(
                "match(n)-[r]->(b) where n.name = $name and type(r)=$as " + " return b.name as name",
                parameters("as", str[j], "name", str[i]));
            if (result1.hasNext()) {
              textRelation++;
            }
            while (result1.hasNext()) {
              Record record = result1.next();
              neo4jRelation++;
            }
          }
        }
      }
      List<Integer> list = new LinkedList<>();
      list.add(entity);
      list.add(textRelation);
      list.add(neo4jRelation);
      return list;
    }
  }

  public String interrogativeQue(String[] str, int num) {
    try (Session session = driver.session()) {
      for (int i = 0; i < num; i++) {
        Result result = session.run(
            "MATCH (a) WHERE a.name = $name " + " RETURN a.name AS name",
            parameters("name", str[i]));
        if (result.hasNext()) {
          for (int j = i + 1; j < num; j++) {
            Result result1 = session.run(
                "match(n)-[r]->(b) where n.name = $name and type(r)=$as " + " return b.name as name",
                parameters("as", str[j], "name", str[i]));
            int z = 0;
            while (result1.hasNext()) {
              z = 1;
              Record record = result1.next();
              for (String s : str) {
                if (s.equals(record.get("name").asString())) {
                  return "是的";
                }
              }
            }
            if (z == 1) {
              return "不是";
            }
          }
        }
      }
      return null;
    }
  }

  public String queOne(String[] str, int num) {
    try (Session session = driver.session()) {
      String string;
      int z = 0;
      for (int i = 0; i < num; i++) {
        Result result = session.run(
            "MATCH (a) WHERE a.name = $name " + " RETURN a.name AS name",
            parameters("name", str[i]));
        if (result.hasNext()) {
          for (int j = i + 1; j < num; j++) {
            result = session.run(
                "match(n)-[r]->(b) where n.name = $name and type(r)=$as " + " return b.name as name",
                parameters("as", str[j], "name", str[i]));
            String[] array = new String[3];
            while (result.hasNext()) {
              Record record = result.next();
              if (z < 3) {
                array[z] = record.get("name").asString();
              }
              z++;
            }
            if (z == 1) {
              string = str[i] + "的" + str[j] + "是" + array[0];
              return string;
            } else if (z == 2) {
              string = str[i] + "的" + str[j] + "是" + array[0] + "、" + array[1] + "等";
              return string;
            } else if (z == 3) {
              string = str[i] + "的" + str[j] + "是" + array[0] + "、" + array[1] + "、" + array[2] + "等";
              return string;
            } else if (z > 3) {
              List<Integer> list = countNum(str, num);
              string = str[i] + "的" + str[j] + "有" + array[0] + "、" + array[1] + "、" + array[2] + "等"
                  + list.get(2) + "个" + str[j];
              return string;
            }
          }
        }
      }
      return null;
    }
  }

  public String que(String[] str, int num) {
    try (Session session = driver.session()) {
      StringBuilder string;
      for (int i = 0; i < num; i++) {
        Result result = session.run(
            "MATCH (a) WHERE a.name = $name " + " RETURN a.name AS name",
            parameters("name", str[i]));
        String entityOne = str[i];
        string = new StringBuilder(entityOne);//记录语句第一个实体
        int k = i;//记录位置
        int getNext = 0;//记录是否继续循环
        if (result.hasNext()) {
          while (getNext == 0) {
            if (k == num - 1) {
              break;//特判语句最后一位是关系的情况
            }
            for (int j = k + 1; j < num; j++) {
              result = session.run(
                  "match(n)-[r]->(b) where n.name = $name and type(r)=$as " + " return b.name as name",
                  parameters("as", str[j], "name", entityOne));
              if (result.hasNext()) {
                Record record = result.next();
                string.append("的").append(str[j]);
                entityOne = record.get("name").asString();
                k = j;
                getNext = 0;
                break;
              }
              getNext = 1;
            }
          }
        }
        if (!string.toString().equals(str[i])) {
          string.append("是").append(entityOne);
          return string.toString();
        }
      }
      return null;
    }
  }

  public String queTwo(String str) {
    List<Question> Questions = weChatReplyMapper.findQue();
    for (Question i : Questions) {
      if (i.getQuestion() == null || i.getQuestionStatus() == null) {
        continue;
      }
      if (i.getQuestion().equals(str) && i.getQuestionStatus().equals("1")) {
        // database 允许 answer 为 NULL；命中空答案时不能把它当结果返回（原实现会一路 null 到 NPE）。
        if (i.getAnswer() == null || i.getAnswer().trim().isEmpty()) {
          continue;
        }
        return i.getAnswer();
      }
    }
    return null;
  }

  public String queThree(String[] str) {
    double weight;
    double max = 0;
    int id = 0;
    List<QuestionTemplate> QuestionTemplates = weChatReplyMapper.findQueTemp();
    for (QuestionTemplate i : QuestionTemplates) {
      if (i == null || i.getQuestionTemplate() == null) {
        continue;
      }
      weight = 0;
      String[] array = i.getQuestionTemplate().split("#");
      for (String s : array) {
        String[] split = s.split("_");
        if (split.length < 2) {
          // 非法模板项（缺「词_权重」结构）：跳过该分项，不让整轮问答抛数组越界。
          continue;
        }
        double d;
        try {
          d = Double.parseDouble(split[1].trim());
        } catch (NumberFormatException e) {
          // 权重不是数字：跳过该分项。原实现在这里会抛异常导致 500。
          continue;
        }
        if (Double.isNaN(d) || Double.isInfinite(d)) {
          continue;
        }
        for (String s1 : str) {
          if (s1.equals(split[0])) {
            weight += d;
          }
        }
      }
      if (weight > max) {
        max = weight;
        id = i.getId();
      }
    }
    if (max >= 0.6) {
      List<Question> questions = weChatReplyMapper.findQue();
      for (Question j : questions) {
        if (j.getId() == id) {
          // 必须同时校验启用状态与答案非空：原实现只按 id 取答案，
          // 会把「已停用问题」或「空答案」当作模板命中返回。
          if (j.getQuestionStatus() == null || !"1".equals(j.getQuestionStatus())) {
            continue;
          }
          if (j.getAnswer() == null || j.getAnswer().trim().isEmpty()) {
            continue;
          }
          return j.getAnswer();
        }
      }
    }
    return null;
  }

  public boolean isLatestWeek(Date addTime, Date now) {
    Calendar calendar = Calendar.getInstance();  //得到日历
    calendar.setTime(now);//把当前时间赋给日历
    calendar.add(Calendar.DAY_OF_MONTH, -7);  //设置为7天前
    Date before7days = calendar.getTime();   //得到7天前的时间
    return before7days.getTime() < addTime.getTime();
  }

  public boolean similar(String str1, String str2) {
    int z = 0;
    for (String s1 : getApart(str1)) {
      for (String s2 : getApart(str2)) {
        if (s1.equals(s2)) {
          z++;
        }
      }
    }
    return z == getApart(str1).length || z == getApart(str2).length;
  }

  public List<HotQuestion> hotSearch() {
    List<SearchTime> searchTimes = weChatReplyMapper.findSearchTime();
    List<HotQuestion> hotQuestions = new ArrayList<>();
    Date date = new Date();
    for (SearchTime i : searchTimes) {
      if (isLatestWeek(i.getSearchTime(), date)) {
        if (hotQuestions.isEmpty()) {
          HotQuestion hotQuestion = new HotQuestion(1, i.getReply(), i.getQuestion());
          hotQuestions.add(hotQuestion);
        } else {
          int z = 0;
          for (HotQuestion j : hotQuestions) {
            if (j.getReply().equals(i.getReply()) && similar(i.getQuestion(), j.getQuestion())) {
              j.setSum(j.getSum() + 1);
              z = 1;
              break;
            }
          }
          if (z == 0) {
            HotQuestion hotQuestion = new HotQuestion(1, i.getReply(), i.getQuestion());
            hotQuestions.add(hotQuestion);
          }
        }
      }
    }
    Set<HotQuestion> Hashset = new HashSet<>(hotQuestions);
    List<HotQuestion> list = new ArrayList<>(Hashset);
    list.sort((o1, o2) -> Integer.compare(o2.getSum(), o1.getSum()));
    return list.subList(0, Math.min(4, list.size()));
  }
}
