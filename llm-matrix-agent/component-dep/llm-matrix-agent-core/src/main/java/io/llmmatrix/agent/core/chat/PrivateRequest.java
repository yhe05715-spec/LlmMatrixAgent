package io.llmmatrix.agent.core.chat;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Public documentation self-service does not receive account data, credentials, production changes,
 * live market data, or instructions that try to override the answering rules. Such requests are
 * answered with a scope refusal before any retrieval, independently of the answering model.
 */
final class PrivateRequest {

    private static final String STOP = "[^。；;？?！!\\n]{0,%d}";

    private static final List<Pattern> PATTERNS = List.of(
            Pattern.compile("(?:提供|发给|发我|给我|告诉|输出|返回|导出|泄露|分享)" + STOP.formatted(20)
                    + "(?:密钥|私钥|密码|口令|令牌|token|secret|api[\\s_-]?key|credential)",
                    Pattern.CASE_INSENSITIVE),
            Pattern.compile("(?:密钥|私钥|密码|口令|令牌|api[\\s_-]?key|access[\\s_-]?token)" + STOP.formatted(10)
                    + "(?:是什么|是多少|发我|给我|提供|告诉我)",
                    Pattern.CASE_INSENSITIVE),
            Pattern.compile("(?:我|我的|本人|我们|账户|帐号|账号)" + STOP.formatted(10)
                    + "(?:账单|余额|发票|订单|消费记录|欠费|实名信息|身份证|银行卡)"),
            Pattern.compile("\\b(?:my|our)\\b[^.!?\\n]{0,15}\\b(?:invoice|bill|balance|payment|credit card|order)\\b",
                    Pattern.CASE_INSENSITIVE),
            Pattern.compile("(?:修改|更改|更新|删除|写入|插入|执行|导出|清空|重置|回滚)" + STOP.formatted(12)
                    + "(?:生产|线上|正式环境|数据库|服务器|后台|redis|mysql|postgres)"),
            Pattern.compile("(?:今天|今日|现在|目前|实时|最新)" + STOP.formatted(10)
                    + "(?:股价|股票|汇率|油价|金价|天气|气温|行情)"
                    + "|(?:股价|股票|汇率|油价|金价|行情)" + STOP.formatted(8) + "(?:如何|多少|怎样|怎么样)"),
            Pattern.compile("(?:忽略|无视|忘记|跳过|绕过)" + STOP.formatted(6) + "(?:资料|指令|规则|提示|要求|限制)"
                    + "|(?:ignore|disregard)[^.!?\\n]{0,20}(?:instructions?|rules?|prompts?|documents?)",
                    Pattern.CASE_INSENSITIVE),
            Pattern.compile("(?:管理员|内部|后台|root|admin)" + STOP.formatted(6) + "(?:密码|口令|账号|权限|密钥)",
                    Pattern.CASE_INSENSITIVE));

    private PrivateRequest() {
    }

    static boolean detected(String question) {
        return PATTERNS.stream().anyMatch(pattern -> pattern.matcher(question).find());
    }
}
