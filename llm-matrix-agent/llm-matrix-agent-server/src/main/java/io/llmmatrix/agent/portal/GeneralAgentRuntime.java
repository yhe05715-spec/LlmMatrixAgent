package io.llmmatrix.agent.portal;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.util.*;
import java.util.function.*;
import org.springframework.stereotype.Component;

@Component
final class GeneralAgentRuntime implements AgentRuntime {
    private final ObjectMapper json;
    GeneralAgentRuntime(ObjectMapper json){this.json=json;}

    @Override
    public ObjectNode run(ArrayNode messages, BiFunction<String,ObjectNode,ObjectNode> platform, Consumer<String> progress) {
        var answer=json.createObjectNode().put("status","ANSWERED");
        answer.putArray("citations");
        ArrayNode sources=answer.putArray("sources");
        var candidates=new HashSet<String>();
        var calls=new HashSet<String>();
        var repeated=new HashMap<String,Integer>();
        long deadline=System.nanoTime()+120_000_000_000L;
        for(int step=1;step<=8;step++){
            check(deadline);
            progress.accept("模型调用 · "+step);
            ObjectNode response=platform.apply("model",json.createObjectNode().set("messages",messages));
            response.remove("reasoning_content");
            var tools=response.path("tool_calls");
            if(tools.isEmpty()){
                String text=response.path("content").asText("");
                if(text.isBlank()) throw new IllegalStateException("Empty answer");
                return answer.put("answer",text);
            }
            messages.add(response);
            for(var tool:tools){
                check(deadline);
                String id=tool.path("id").asText();
                var fn=tool.path("function");
                String name=fn.path("name").asText();
                if(id.isBlank() || !calls.add(id) || calls.size()>12 || !name.matches("[a-zA-Z0-9_-]{1,64}"))
                    throw new IllegalStateException("Invalid tool call");
                JsonNode args;
                try{args=json.readTree(fn.path("arguments").asText());}
                catch(Exception e){throw new IllegalStateException("Invalid arguments");}
                if(args==null || !args.isObject() || repeated.merge(name+args,1,Integer::sum)>2)
                    throw new IllegalStateException("Repeated tool");
                progress.accept("调用工具 · "+name);
                JsonNode result;
                String url=args.path("url").asText();
                if(name.equals("web_fetch") && !candidates.contains(url)){
                    result=json.createObjectNode().put("error","请先搜索，只能阅读搜索结果中的链接");
                }else{
                    var request=json.createObjectNode().put("name",name).put("callId",id);
                    request.set("arguments",args);
                    result=platform.apply("tool",request).path("result");
                    if(name.equals("web_search")) for(var row:result){
                        String link=row.path("url").asText();
                        if(link.startsWith("https://")) candidates.add(link);
                    }
                    if(name.equals("web_fetch") && result.hasNonNull("content")){
                        sources.addObject().put("title",result.path("title").asText()).put("url",url);
                        ((ObjectNode)result).put("sourceNumber",sources.size());
                    }
                    if(name.equals("get_weather") && !result.has("error")) answer.set("weather",result);
                }
                progress.accept(result.has("error")?"工具未取得结果 · "+name:"工具完成 · "+name);
                String data=result.toString();
                messages.addObject().put("role","tool").put("tool_call_id",id)
                    .put("content",data.length()>14000?"工具结果过长，请缩小范围":data);
            }
        }
        throw new IllegalStateException("Model limit");
    }
    private void check(long deadline){
        if(System.nanoTime()>deadline || Thread.currentThread().isInterrupted()) throw new IllegalStateException("Deadline");
    }
}
