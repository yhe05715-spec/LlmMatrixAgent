package io.llmmatrix.platform;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import io.llmmatrix.platform.api.*;
import java.util.*;
import java.time.Duration;
import java.net.URI;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.*;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClient;

@RestController
@RequestMapping("/api/v1/general")
class GeneralCloud {
    final RestClient client;
    final GeneralTools tools;
    final JdbcClient db;
    final ObjectMapper json;
    final boolean ready;

    GeneralCloud(@Value("${DEEPSEEK_API_KEY:}") String key, GeneralTools tools,JdbcClient db,ObjectMapper json){
        this.tools=tools;
        this.db=db;
        this.json=json;
        ready=!key.isBlank() && !key.equals("synthetic-provider-key");
        var factory=new JdkClientHttpRequestFactory(java.net.http.HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
        factory.setReadTimeout(Duration.ofSeconds(35));
        client=RestClient.builder().baseUrl("https://api.deepseek.com/v1")
            .defaultHeader("Authorization","Bearer "+key).requestFactory(factory).build();
    }

    private ApiException bad(){return new ApiException(400,"INVALID_REQUEST","无效请求");}

    private RestClient.RequestBodySpec post(String path) {
        if(!ready) throw new ApiException(503,"CLOUD_DISABLED","云端模型未配置");
        return client.post().uri(path);
    }

    private JsonNode request(String path,Object body) {
        return post(path).contentType(MediaType.APPLICATION_JSON).body(body).retrieve().body(JsonNode.class);
    }

    JsonNode web(String name,JsonNode args) {
        if(name.equals("web_search")){
            var result=request("/tools/search",Map.of("query",args.path("query").asText(),"count",5));
            ArrayNode rows=json.createArrayNode();
            for(var item:result.path("results")) rows.addObject().put("url",item.path("url").asText())
                    .put("title",item.path("title").asText()).put("snippet",item.path("snippet").asText());
            return rows;
        }
        String url=args.path("url").asText();
        var uri=URI.create(url);
        if(!name.equals("web_fetch") || !"https".equals(uri.getScheme()) || uri.getUserInfo()!=null ||
           uri.getHost()==null || !uri.getHost().matches("[a-zA-Z0-9.-]+[.][a-zA-Z]{2,}") ||
           uri.getPort()!=-1 || url.contains("?") && url.toLowerCase(Locale.ROOT).matches(".*(token|signature|key)=.*")) throw bad();
        var result=request("/tools/fetch",Map.of("url",url));
        String content=result.path("content").asText();
        if(content.isBlank()) throw bad();
        return json.createObjectNode().put("url",url).put("title",result.path("title").asText())
                .put("content",content.substring(0,Math.min(8000,content.length())));
    }

    private UUID owned(JsonNode body){
        UUID run=UUID.fromString(body.path("runId").asText());
        return db.sql("""
          SELECT thread_id FROM harness_run WHERE run_id=? AND owner_key=? AND app='general-assistant'
          AND state='RUNNING' AND deadline>now() AND thread_id IS NOT NULL
          """).params(run,UUID.fromString(body.path("owner").asText())).query(UUID.class).optional().orElseThrow(this::bad);
    }

    @PostMapping("/image")
    Object image(@RequestBody JsonNode body)throws Exception{
        UUID thread=owned(body);
        byte[] data=body.path("image").binaryValue();
        if(data==null || data.length>2097152) throw bad();
        try(var stream=new javax.imageio.stream.MemoryCacheImageInputStream(new java.io.ByteArrayInputStream(data))){
            var readers=javax.imageio.ImageIO.getImageReaders(stream);
            if(!readers.hasNext()) throw bad();
            var reader=readers.next();
            try{
                reader.setInput(stream);
                String format=reader.getFormatName().toLowerCase(Locale.ROOT);
                if(!Set.of("jpeg","png").contains(format) || (long)reader.getWidth(0)*reader.getHeight(0)>12000000) throw bad();
                return Map.of("id",db.sql("INSERT INTO harness_attachment(owner_key,thread_id,mime,data) VALUES (?,?,?,?) RETURNING id")
                    .params(UUID.fromString(body.path("owner").asText()),thread,"image/"+format,data).query(UUID.class).single());
            }finally{reader.dispose();}
        }
    }

    private static final Set<String> DSH_TOOLS = Set.of("get_weather", "web_search", "web_fetch");

    @PostMapping("/catalog")
    Object catalog(@RequestBody ObjectNode body) {
        owned(body);
        return Map.of("names", tools.available().stream().map(GeneralTools.Tool::name)
                .filter(DSH_TOOLS::contains).toList());
    }

    static Number tokenCount(JsonNode usage, String field) {
        JsonNode value = usage.path(field);
        return value.isIntegralNumber() && value.canConvertToLong() && value.longValue() >= 0 ? value.numberValue() : null;
    }

    private Integer roundNo(JsonNode body) {
        int n=body.path("roundNo").asInt();
        return n>=1 && n<=8?n:null;
    }

    @PostMapping("/model")
    JsonNode model(@RequestBody ObjectNode body){
        UUID thread=owned(body);
        var messages=body.path("messages");
        if(!messages.isArray() || messages.size()>42 || messages.toString().length()>150000) throw bad();
        for(var msg:messages) {
            if(msg.path("content").isArray()) throw bad();
            if(msg.has("attachment")){
                var m=(ObjectNode)msg;
                var uri=db.sql("SELECT mime,data FROM harness_attachment WHERE id=? AND owner_key=? AND thread_id=?")
                        .params(UUID.fromString(m.remove("attachment").asText()),UUID.fromString(body.path("owner").asText()),thread)
                        .query((rs,n)->"data:"+rs.getString(1)+";base64,"+Base64.getEncoder().encodeToString(rs.getBytes(2)))
                        .optional().orElseThrow(this::bad);
                String text=m.path("content").asText();
                var blocks=m.putArray("content");
                blocks.addObject().put("type","text").put("text",text);
                blocks.addObject().put("type","image_url").putObject("image_url").put("url",uri);
            }
        }
        ObjectNode payload=json.createObjectNode().put("model","deepseek-flash").put("max_tokens",2200);
        payload.set("messages",messages);
        payload.putObject("thinking").put("type","disabled");
        ArrayNode definitions=json.createArrayNode();
        for(var tool:tools.available()){
            if ("dsh".equals(body.path("runtime").asText()) &&
                    (!DSH_TOOLS.contains(tool.name()) || !body.path("allowed").isArray()
                    || !json.convertValue(body.path("allowed"), List.class).contains(tool.name()))) continue;
            definitions.addObject().put("type","function").putObject("function").put("name",tool.name())
                .put("description",tool.description()).set("parameters",tool.schema());
        }
        if(!definitions.isEmpty()) payload.set("tools",definitions);
        var diagnostic=CallDiagnostic.model(messages,definitions.size());
        boolean success=false;
        long start=System.nanoTime();
        JsonNode response=null;
        try{
            response=request("/chat/completions",payload);
            var choice=response.path("choices").path(0);
            if(!Set.of("stop","tool_calls").contains(choice.path("finish_reason").asText())) throw bad();
            success=true;
            return choice.path("message");
        }finally{
            diagnostic.finish(response);
            JsonNode usage=response==null?json.createObjectNode():response.path("usage");
            db.sql("""
              INSERT INTO model_call_log(id,trace_id,request_id,app,purpose,model,status,latency_ms,input_tokens,output_tokens,run_id,round_no,diagnostic)
              VALUES(gen_random_uuid(),?,?,'general-assistant','CHAT','deepseek-flash',?,?,?,?,?,?,?::jsonb)
              """).params(RequestContext.traceId(),RequestContext.requestId(),success?"SUCCESS":"FAILED",
              (System.nanoTime()-start)/1000000,tokenCount(usage,"prompt_tokens"),tokenCount(usage,"completion_tokens"),
              UUID.fromString(body.path("runId").asText()),roundNo(body),diagnostic.encode()).update();
        }
    }

    @PostMapping("/tool")
    JsonNode tool(@RequestBody ObjectNode body){
        owned(body);
        String name=body.path("name").asText();
        var id=db.sql("INSERT INTO harness_tool_execution(run_id,tool_name,call_id,status,round_no) VALUES (?,?,?,'RUNNING',?) RETURNING id")
                .params(UUID.fromString(body.path("runId").asText()),name,body.path("callId").asText(),roundNo(body)).query(UUID.class).single();
        var diagnostic=CallDiagnostic.tool(body.path("arguments"));
        boolean success=false;
        try{
            var result=tools.execute(name,body.path("arguments"),this,diagnostic);
            diagnostic.result(result);
            success=true;
            return result;
        }finally{
            db.sql("UPDATE harness_tool_execution SET status=?,diagnostic=?::jsonb,latency_ms=extract(epoch FROM clock_timestamp()-created_at)*1000 WHERE id=?")
                .params(success?"SUCCESS":"FAILED",diagnostic.encode(),id).update();
        }
    }

    @PostMapping("/speech")
    JsonNode speech(@RequestBody JsonNode body)throws Exception{
        if(body.has("audio")){
            byte[] data=body.path("audio").binaryValue();
            if(data.length>4000000 || data.length<44 || data[0]!='R'||data[1]!='I'||data[2]!='F'||data[3]!='F') throw bad();
            var form=new LinkedMultiValueMap<String,Object>();
            form.add("file",new ByteArrayResource(data){public String getFilename(){return "voice.wav";}});
            var result=post("/tools/asr").contentType(MediaType.MULTIPART_FORM_DATA).body(form).retrieve().body(JsonNode.class);
            return json.createObjectNode().put("text",result.path("text").asText());
        }
        String text=body.path("text").asText();
        if(text.isBlank() || text.length()>6000) throw bad();
        var audio=post("/tools/tts").contentType(MediaType.APPLICATION_JSON).body(Map.of("text",text,"format","wav"))
                .retrieve().body(byte[].class);
        return json.createObjectNode().put("audio",audio);
    }
}
