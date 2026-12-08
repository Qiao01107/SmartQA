package com.example.springboot.service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 人员身份类问题的启发式识别（与图谱无关，作为 {@code :Person} 精确匹配的补充）。
 *
 * <p><b>为什么需要它</b>：原有护栏只认图谱里登记过的 {@code :Person} 节点。
 * 如果某个人名只出现在 FAQ/模板里（或根本没入图谱），问题仍会走正常检索，
 * 可能在重名场景下给出错误答案。知识库的范围是通用知识，不承担个人身份查询，
 * 因此这里在「问题同时包含身份属性词 + 疑似姓名」时提前判定为身份类问题。
 *
 * <p><b>为什么用姓氏白名单而不是任意 2-4 字中文</b>：后者会把「软件工程」「数据结构」
 * 这类领域名词误判成人名，导致正常知识问题被拒答。以百家姓开头 + 长度 2~3 字，
 * 能覆盖「张三」「欧阳修」「王老师」等常见指代，同时把领域名词挡在外面。
 *
 * <p>本类只做判定，不返回任何个人属性，也不访问数据库。
 */
public final class IdentityGuard {

  /** 常见姓氏（覆盖绝大多数中文姓名；不在表内的姓名由图谱精确匹配兜底）。 */
  private static final String SURNAMES =
      "赵钱孙李周吴郑王冯陈褚卫蒋沈韩杨朱秦尤许何吕施张孔曹严华金魏陶姜戚谢邹喻"
          + "柏水窦章云苏潘葛奚范彭郎鲁韦昌马苗凤花方俞任袁柳鲍史唐费廉岑薛雷贺倪汤"
          + "滕殷罗毕郝邬安常乐于时傅皮卞齐康伍余元卜顾孟平黄和穆萧尹姚邵湛汪祁毛禹"
          + "狄米贝明臧计伏成戴谈宋茅庞熊纪舒屈项祝董梁杜阮蓝闵席季麻强贾路娄危江童"
          + "颜郭梅盛林刁钟徐邱骆高夏蔡田樊胡凌霍虞万支柯管卢莫房裘缪干解应宗丁宣邓"
          + "郁单杭洪包诸左石崔吉龚程邢滑裴陆荣翁荀羊惠甄曲家封芮储靳段富巫乌焦巴弓"
          + "牧隗山谷车侯全班秋仲伊宫宁仇栾暴甘厉戎祖武符刘景詹束龙叶幸司韶黎薄印宿"
          + "白怀蒲邰鄂索咸赖卓蔺屠蒙池乔阴胥苍双闻莘党翟谭贡劳姬申扶堵冉宰郦雍桑桂"
          + "牛寿通边扈燕冀浦尚农温别庄晏柴瞿阎慕连茹习宦艾鱼容向古易慎戈廖庾终暨居"
          + "衡步都耿满弘匡国文寇广禄阙东欧沃利蔚越隆师巩聂晁融冷辛那简饶曾沙鞠丰巢"
          + "关相查后荆红游权盖益桓公";

  /**
   * 身份属性词：出现这些词，说明问的是「某个人」的属性，而不是通用概念。
   *
   * <p>刻意不包含「定义/原理/组成」等知识词，避免把正常问题误判为身份查询。
   */
  private static final String[] IDENTITY_ATTRIBUTES = {
      "职称", "职务", "职位", "岗位", "工号", "工资", "薪资", "收入", "电话", "手机号",
      "联系方式", "身份证", "住址", "家庭住址", "年龄", "多大", "几岁", "生日", "出生",
      "学历", "毕业院校", "邮箱", "部门", "所属", "院长", "校长", "主任", "经理", "老板",
      "领导", "导师", "配偶", "家庭成员", "是谁", "叫什么"
  };

  /** 疑似姓名：姓氏开头 + 1~2 个汉字，后接「的/空格/标点/是/在/有」或句尾。 */
  private static final Pattern NAME_PATTERN = Pattern.compile(
      "([" + SURNAMES + "][\\p{IsHan}]{1,2})(?=[的\\s，。？！、,?!.]|是|在|有|$)");

  private IdentityGuard() {
  }

  /**
   * 判断问题是否属于「具体个人身份查询」。
   *
   * @param question 用户问题原文
   * @return 命中的疑似姓名；不属于身份类问题或没有人名时返回空列表
   */
  public static List<String> detect(String question) {
    if (question == null || question.isBlank() || !hasIdentityAttribute(question)) {
      return List.of();
    }
    Matcher matcher = NAME_PATTERN.matcher(question);
    Set<String> names = new LinkedHashSet<>();
    while (matcher.find()) {
      String candidate = matcher.group(1);
      // 「张三的」由 lookahead 排除；这里再挡一次明显不是姓名的短词。
      if (candidate.length() >= 2) {
        names.add(candidate);
      }
    }
    return new ArrayList<>(names);
  }

  private static boolean hasIdentityAttribute(String question) {
    for (String attribute : IDENTITY_ATTRIBUTES) {
      if (question.contains(attribute)) {
        return true;
      }
    }
    return false;
  }
}
