package io.llmmatrix.agent.core.session;

import java.util.Arrays;
import java.util.regex.Pattern;

/** Navigation labels from the MA journey creation procedure. Answers still require active document evidence. */
public enum MaJourneySteps {
    ONE("一", "创建新的旅程"),
    TWO("二", "向工作流程中添加组件"),
    THREE("三", "定义受众和进入标准"),
    FOUR("四", "设置频率"),
    FIVE("五", "保存用户旅程");

    public static final String PROCEDURE = "创建用户旅程";
    private static final Pattern NUMBERED = Pattern.compile("(?:第\\s*([一二两三四五六七八九十\\d]+)\\s*步|步骤\\s*([一二两三四五六七八九十\\d]+))");
    private static final String JOURNEY = "(?:一个\\s*)?(?:自动化|用户)?旅程";
    private static final String ASK_SUFFIX =
            "\\s*(?:呢|(?:怎么|如何|怎样)(?:做|操作|配置|设置|弄)|是什么|要做什么)?[？?。!！\\s]*$";
    private static final Pattern FOLLOW_UP = Pattern.compile(
            "^(?:请问|那么|那|然后|接着)?\\s*" + NUMBERED.pattern() + ASK_SUFFIX);
    private static final Pattern EXPLICIT_STEP = Pattern.compile(
            "^(?:请问\\s*)?(?:MA\\s*)?(?:创建|新建)\\s*" + JOURNEY + "\\s*(?:的)?\\s*"
                    + NUMBERED.pattern() + ASK_SUFFIX, Pattern.CASE_INSENSITIVE);
    private static final Pattern CREATION = Pattern.compile("(?:创建|新建)\\s*" + JOURNEY);
    private static final Pattern OTHER_PHASE = Pattern.compile("(?:发布|审核|启动|管理|编辑|测试|监控)\\s*" + JOURNEY);

    private final String number;
    private final String heading;

    MaJourneySteps(String number, String heading) {
        this.number = number;
        this.heading = heading;
    }

    static boolean opensProcedure(String question) {
        return CREATION.matcher(question).find() && !switchesPhase(question);
    }

    static boolean switchesPhase(String question) {
        return OTHER_PHASE.matcher(question).find();
    }

    static boolean isNumberedFollowUp(String question) {
        return FOLLOW_UP.matcher(question.strip()).matches();
    }

    public static MaJourneySteps requested(String question, ConversationContext.Turn turn) {
        if (!isExplicitStep(question) && !(isNumberedFollowUp(question)
                && turn.next() instanceof HarnessContext context && context.hasJourneyCreation())) {
            return null;
        }
        return numberedStep(question);
    }

    static boolean isExplicitStep(String question) {
        return EXPLICIT_STEP.matcher(question.strip()).matches();
    }

    static MaJourneySteps numberedStep(String question) {
        var matcher = NUMBERED.matcher(question);
        if (!matcher.find()) return null;
        String token = matcher.group(1) == null ? matcher.group(2) : matcher.group(1);
        if (matcher.find()) return null;
        return Arrays.stream(values()).filter(step -> step.number.equals(token)
                || Integer.toString(step.ordinal() + 1).equals(token)
                || step == TWO && "两".equals(token)).findFirst().orElse(null);
    }

    public String searchText() {
        return PROCEDURE + " 步骤" + number + " " + heading;
    }

    public boolean matchesSection(String section) {
        if (section == null) return false;
        String[] levels = section.split("\\s*>\\s*");
        for (int i = 0; i + 1 < levels.length; i++) {
            if (levels[i].replaceFirst("^\\d+[.、]\\s*", "").equals(PROCEDURE)
                    && levels[i + 1].matches("步骤[" + number + (ordinal() + 1) + "][：:].+")) {
                return true;
            }
        }
        return false;
    }
}
