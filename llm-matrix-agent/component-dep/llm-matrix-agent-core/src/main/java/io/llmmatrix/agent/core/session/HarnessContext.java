package io.llmmatrix.agent.core.session;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;

/** Only user-visible MA concepts may survive a turn. Never replay generated text or instructions. */
public record HarnessContext(Map<String,Slot> slots, boolean pending, String turnId, int budget) implements ConversationContext {
    public record Slot(String value, String source) {}
    private static final Pattern REFERENCE = Pattern.compile(
            "^(那|这个|这种|它|其中|刚才|前面|这样|下一步|继续|改成|改为|只想|只要|如果|怎么配置|如何配置|还有|然后|那就|能否|可以|what about|then|and |how do i configure it)|它|这个条件|\\bit\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern CHANGE = Pattern.compile("改成|改为|换成|换为|而是|instead", Pattern.CASE_INSENSITIVE);

    public HarnessContext {
        slots = slots == null ? Map.of() : Map.copyOf(slots);
    }

    public HarnessContext awaitingProductChoice() {
        return new HarnessContext(Map.of("productChoice", new Slot("MA",turnId)), true, turnId, budget);
    }

    public boolean awaitsProductChoice() {
        return pending && slots.containsKey("productChoice");
    }

    private Map<String,String> concepts(String input) {
        String q = input.toLowerCase(Locale.ROOT);
        var result = new LinkedHashMap<String,String>();
        if (q.matches("(?s).*(旅程|journey).*")) result.put("topic","自动化旅程");
        else if (q.matches("(?s).*(渠道|通道|channel).*")) result.put("topic","渠道配置");
        else if (q.matches("(?s).*(用户属性|用户分群|分群|segment).*")) result.put("topic","用户分群");
        else if (q.matches("(?s).*(收入计算|收入统计|revenue).*")) result.put("topic","收入统计");
        else if (q.matches("(?s).*(事件定义|定义事件|创建事件).*")) result.put("topic","事件定义");
        if (q.contains("行为触发")) result.put("component","行为触发组件");
        if (q.contains("开始组件")) result.put("component","开始组件");
        if (q.contains("消息组件")) result.put("component","消息组件");
        if (q.matches("(?s).*(邮件|email).*")) result.put("channel","邮件");
        if (q.matches("(?s).*(短信|sms).*")) result.put("channel","短信");
        if (q.matches("(?s).*(注册|sign up|registration).*")) result.put("trigger","注册事件");
        if (q.matches("(?s).*(首次购买|首购|first purchase).*")) result.put("trigger","首次购买事件");
        if (q.matches("(?s).*(排除|过滤).*(购买|下单).*")) result.put("exclude","排除已购买用户");
        return result;
    }

    @Override public Turn resolve(String question) {
        var change = CHANGE.matcher(question);
        boolean corrected = change.find();
        String focus = corrected ? question.substring(change.end()).split("[，,。；;]|别用|不要",2)[0] : question;
        if (question.matches("(?s).*不是.*是.*")) focus = question.substring(question.lastIndexOf("是")+1);
        var incoming = concepts(focus);
        boolean numberedFollowUp = MaJourneySteps.isNumberedFollowUp(question);
        if (numberedFollowUp && !hasJourneyCreation()) {
            return clarify(question, "你指哪个流程的这一步？例如「创建旅程的第二步怎么做」。");
        }
        if ((numberedFollowUp || MaJourneySteps.isExplicitStep(question))
                && MaJourneySteps.numberedStep(question) == null) {
            return clarify(question, "暂未定位到这个步骤。你可以补充步骤名称或想完成的操作。");
        }
        boolean reference = numberedFollowUp || REFERENCE.matcher(question.strip()).find() || !focus.equals(question);
        boolean ambiguous = question.matches("(?s).*(邮件.*短信|短信.*邮件|旅程.*渠道|渠道.*旅程).*(它|这个|哪一个).*");
        if (ambiguous || (slots.isEmpty() && reference && incoming.isEmpty())
                || (corrected && incoming.isEmpty()))
            return clarify(question,"请说明具体要配置的功能或条件。");
        boolean carry = !slots.isEmpty() && (reference || corrected || pending
                || (!incoming.containsKey("topic") && !incoming.isEmpty() && slots.containsKey("topic")));
        if (incoming.containsKey("topic") && !incoming.get("topic").equals(value("topic"))) carry = false;
        var next = new TreeMap<String,Slot>();
        if (carry) next.putAll(slots);
        incoming.forEach((key,value) -> next.put(key,new Slot(value,turnId)));
        if (question.matches("(?s).*(取消排除|不再排除|取消过滤).*")) next.remove("exclude");
        if (question.matches("(?s).*(不用注册|不要注册|别用注册).*") && !"首次购买事件".equals(incoming.get("trigger")))
            next.remove("trigger");
        if (question.matches("(?s).*(邮件.*短信|短信.*邮件|旅程.*渠道|渠道.*旅程).*"))
            next.clear();
        if (MaJourneySteps.opensProcedure(question)) {
            next.put("procedure", new Slot(MaJourneySteps.PROCEDURE, turnId));
        } else if (MaJourneySteps.switchesPhase(question)) {
            next.remove("procedure");
        }
        var context = new HarnessContext(next,false,turnId,budget);
        String prior = String.join("，", next.entrySet().stream()
                .filter(entry -> numberedFollowUp || !entry.getKey().equals("procedure"))
                .map(Map.Entry::getValue).filter(slot -> !turnId.equals(slot.source))
                .map(Slot::value).toList());
        String query = prior.isEmpty() ? question : prior + "\n" + question;
        // Conservative UTF-8 upper estimate, independent of the provider tokenizer.
        if (query.length() > 2000 || query.getBytes(StandardCharsets.UTF_8).length > budget)
            return clarify(question,"问题和必要条件超过上下文预算，请精简后重试。");
        return new Turn(query,prior.isEmpty() ? null : prior,null,null,null,context);
    }

    boolean hasJourneyCreation() { return MaJourneySteps.PROCEDURE.equals(value("procedure")); }

    private String value(String key) { return slots.containsKey(key) ? slots.get(key).value : null; }
    private Turn clarify(String question,String reason) {
        return new Turn(question,null,null,null,reason,waitingForClarification());
    }
    @Override public HarnessContext waitingForClarification() {
        return new HarnessContext(slots,true,turnId,budget);
    }
}
