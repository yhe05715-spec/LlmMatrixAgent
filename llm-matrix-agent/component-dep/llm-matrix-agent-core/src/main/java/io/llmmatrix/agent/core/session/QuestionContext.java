package io.llmmatrix.agent.core.session;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.regex.Pattern;

import io.llmmatrix.agent.api.SupportChat;

public record QuestionContext(String anchor, String platform, String version, int age, boolean awaitingPlatform)
        implements ConversationContext {

    static final QuestionContext EMPTY = new QuestionContext(null, null, null, 10, false);

    private static final int MAX_AGE = 10;
    private static final int HISTORY_BYTE_BUDGET = 2048;
    private static final Pattern VERSION = Pattern.compile(
            "(?i)(?:SDK\\s*(?:版本\\s*)?|版本\\s*|\\bv)([0-9]+(?:\\.(?:[0-9]+|x)){1,3})");
    private static final Pattern FOLLOW_UP = Pattern.compile(
            "^(?:那|这么|这样|这种|那么|它|其中|还有|那样|这两个|这两台|两个|两者|都要|也要|仍然|继续|刚才|上面|前面)");
    private static final Pattern PLATFORM_DEPENDENT = Pattern.compile(
            "(?i)(?:SDK\\s*(?:怎么|如何)?\\s*(?:集成|接入|初始化|安装)|(?:怎么|如何|怎样)(?:集成|接入|初始化|安装)(?:\\s*SDK|客户端)|通知权限|厂商通道|通知栏|角标|通知.{0,16}(?:展开|不弹|没(?:有)?弹|弹窗|不显示|没(?:有)?显示|声音|点击|跳转)|(?:点击|打开)通知)");
    private static final List<Platform> PLATFORMS = List.of(
            new Platform("Android", "(?i)\\bandroid\\b|安卓"),
            new Platform("iOS", "(?i)\\bios\\b|iphone|苹果端"),
            new Platform("HarmonyOS", "(?i)\\bharmonyos\\b|鸿蒙"),
            new Platform("Server", "(?i)\\bserver\\b|服务端|服务器端|REST\\s*API"),
            new Platform("Web", "(?i)\\bweb\\b|网页端"));

    @Override
    public QuestionContext waitingForClarification() {
        return new QuestionContext(anchor, platform, version, age, platform == null);
    }

    @Override
    public Turn resolve(String question) {
        LinkedHashSet<String> mentionedPlatforms = new LinkedHashSet<>();
        for (Platform candidate : PLATFORMS) {
            if (candidate.pattern().matcher(question).find()) {
                mentionedPlatforms.add(candidate.name());
            }
        }
        String explicitPlatform = mentionedPlatforms.size() == 1 ? mentionedPlatforms.getFirst() : null;
        var versionMatcher = VERSION.matcher(question);
        String explicitVersion = versionMatcher.find() ? versionMatcher.group(1) : null;
        boolean hasContext = anchor != null && age < MAX_AGE;
        boolean slotReply = (explicitPlatform != null || explicitVersion != null) && question.length() <= 28
                && question.replaceAll("[\\p{P}\\p{Z}\\s]", "").matches(
                        "(?i)(?:是|用的?是?|平台是?)?(?:Android|安卓|iOS|iPhone|苹果端|鸿蒙|HarmonyOS|Server|服务端|Web|网页端)?(?:SDK|版本|v)?[0-9x]*");
        boolean followUp = FOLLOW_UP.matcher(question).find() || (hasContext && (slotReply
                || (awaitingPlatform && explicitPlatform != null && question.length() <= 28)));
        String selectedPlatform = explicitPlatform;
        String selectedVersion = explicitVersion;
        if (followUp && hasContext && mentionedPlatforms.size() < 2) {
            selectedPlatform = explicitPlatform == null ? platform : explicitPlatform;
            if (explicitVersion == null && (explicitPlatform == null || explicitPlatform.equals(platform))) {
                selectedVersion = version;
            }
        }

        boolean notification = question.contains("通知") || (followUp && hasContext && anchor.contains("通知"));
        if (notification && PLATFORM_DEPENDENT.matcher(question).find()) {
            // The sender's Server platform alone does not determine the receiving device.
            mentionedPlatforms.remove("Server");
            if ("Server".equals(selectedPlatform)) selectedPlatform = null;
        }
        boolean missingPlatform = mentionedPlatforms.isEmpty() && selectedPlatform == null
                && (PLATFORM_DEPENDENT.matcher(question).find() || (followUp && hasContext && awaitingPlatform));
        String clarification = null;
        if (missingPlatform) {
            clarification = notification
                    ? "请补充接收设备的平台（Android、iOS 或 HarmonyOS），以及消息类型（系统通知或应用内消息）。"
                    : "请问你使用的是 Android、iOS、HarmonyOS 还是服务端？如果知道 SDK 版本，也请一起提供。";
        } else if (followUp && !hasContext) {
            clarification = "你指的是哪项推送操作或配置？请把相关场景和条件补充一下。";
        }
        String query = question;
        if (followUp && hasContext && anchor.length() + question.length() + 1 <= SupportChat.MAX_QUESTION_LENGTH) {
            query = anchor + "\n" + question;
        }

        String nextAnchor = followUp && hasContext ? anchor : question;
        if (nextAnchor.getBytes(StandardCharsets.UTF_8).length > HISTORY_BYTE_BUDGET) {
            nextAnchor = null;
        }
        int nextAge = followUp && hasContext ? age + 1 : 0;
        return new Turn(query, null, selectedPlatform, selectedVersion, clarification,
                new QuestionContext(nextAnchor, selectedPlatform, selectedVersion, nextAge, missingPlatform));
    }

    private record Platform(String name, Pattern pattern) {

        private Platform(String name, String regex) {
            this(name, Pattern.compile(regex));
        }
    }
}
