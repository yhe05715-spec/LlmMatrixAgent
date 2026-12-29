package io.llmmatrix.platform;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Set;
import java.util.function.Supplier;

/** Store structural metadata only. Never copy user-provided values or arbitrary JSON keys. */
final class CallDiagnostic {
    private static final Set<String> ROLES = Set.of("system","user","assistant","tool");
    private static final Set<String> FIELDS = Set.of("city","date","query","url");
    private static final Set<String> FINISH = Set.of("stop","tool_calls","length","content_filter");
    private final ObjectNode data = JsonNodeFactory.instance.objectNode();

    static CallDiagnostic model(JsonNode messages,int definitions) {
        var snapshot = new CallDiagnostic();
        var roles = snapshot.data.putArray("roles");
        int images=0;
        for(var message:messages){
            String role=message.path("role").asText();
            roles.add(ROLES.contains(role)?role:"unknown");
            if(message.path("content").isArray()) images++;
        }
        snapshot.data.put("images",images).put("definitions",definitions);
        return snapshot;
    }

    void finish(JsonNode response) {
        String reason=response==null?"error":response.path("choices").path(0).path("finish_reason").asText();
        data.put("finish",FINISH.contains(reason)?reason:"error");
    }

    static CallDiagnostic tool(JsonNode args) {
        var snapshot = new CallDiagnostic();
        var fields=snapshot.data.putObject("arguments");
        snapshot.data.put("argumentCount",args.size());
        for(String key:FIELDS){
            if(!args.has(key)) continue;
            var v=args.path(key);
            fields.put(key,v.isTextual()?"string":v.isBoolean()?"boolean":v.isNumber()?"number":"other");
        }
        return snapshot;
    }

    <T> T stage(String transport,String operation,Supplier<T> request) {
        data.put("transport",transport);
        var step=data.withArray("steps").addObject().put("operation",operation);
        long start=System.nanoTime();
        try {
            T result=request.get();
            step.put("status","SUCCESS");
            return result;
        } catch(RuntimeException ex){
            step.put("status","FAILED");
            throw ex;
        } finally {
            step.put("ms",(System.nanoTime()-start)/1_000_000);
        }
    }

    void result(JsonNode value) {
        if(value==null) return;
        int bytes=value.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        data.put("size",bytes<1024?"<1 KiB":bytes<8192?"1–8 KiB":"≥8 KiB");
        data.put("result",value.isArray()?"array":value.isObject()?"object":"scalar");
        if(value.isArray() || value.isObject()) data.put("items",value.size());
    }

    String encode(){return data.toString();}
}
