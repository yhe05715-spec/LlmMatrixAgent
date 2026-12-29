package io.llmmatrix.platform;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import io.llmmatrix.platform.api.*;
import io.modelcontextprotocol.client.*;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import java.net.URI;
import java.time.Duration;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;
import org.springframework.transaction.annotation.Transactional;

@RestController
class GeneralTools {
    private final JdbcClient db;
    private final ObjectMapper json;
    private final Set<String> allowed;
    @Value("${WEATHER_MCP_ENDPOINT:http://127.0.0.1:8091/mcp}")
    private String weatherEndpoint;

    GeneralTools(JdbcClient db, ObjectMapper json,
            @Value("${MCP_ALLOWED_ORIGINS:http://127.0.0.1:8091}") String origins) {
        this.db=db;
        this.json=json;
        allowed=new HashSet<>(Arrays.asList(origins.split(",")));
    }

    private static ApiException denied() {
        return new ApiException(403,"TOOL_DENIED","工具未授权或地址不在允许范围");
    }

    private McpSyncClient connect(String endpoint) {
        if(endpoint.equals("http://127.0.0.1:8091/mcp")) endpoint=weatherEndpoint;
        URI uri=URI.create(endpoint);
        String origin=uri.getScheme()+"://"+uri.getRawAuthority();
        if (!allowed.contains(origin) || uri.getUserInfo()!=null || uri.getHost()==null ||
                uri.getQuery()!=null || uri.getFragment()!=null || !uri.getPath().matches("/[A-Za-z0-9_/-]+")) throw denied();
        var transport=HttpClientStreamableHttpTransport.builder(origin).endpoint(uri.getPath())
                .connectTimeout(Duration.ofSeconds(3)).build();
        var client=McpClient.sync(transport).requestTimeout(Duration.ofSeconds(12)).build();
        try {
            client.initialize();
            return client;
        } catch(RuntimeException e) {
            client.close();
            throw new ApiException(502,"MCP_OFFLINE","MCP 连接失败");
        }
    }

    @PostMapping("/api/admin/general/discover")
    @Transactional
    public Object discover(@RequestBody Map<String,String> request) {
        String code=request.get("code"), endpoint=request.get("endpoint");
        if(code==null || !code.matches("[a-z][a-z0-9]{1,15}") || endpoint==null) throw denied();
        try(var client=connect(endpoint)) {
            var tools=client.listTools().tools();
            db.sql("INSERT INTO mcp_server(code,endpoint) VALUES (?,?) ON CONFLICT(code) DO NOTHING")
                    .params(code,endpoint).update();
            if(!endpoint.equals(db.sql("SELECT endpoint FROM mcp_server WHERE code=? FOR UPDATE")
                    .param(code).query(String.class).single())) throw denied();
            List<String> names=new ArrayList<>();
            for(var tool:tools) {
                if(!tool.name().matches("[A-Za-z0-9_-]{1,45}")) continue;
                String name=code.equals("weather") && tool.name().equals("get_weather") ? "get_weather" : code+"__"+tool.name();
                names.add(name);
                db.sql("""
                  INSERT INTO agent_tool(name,server_code,remote_name,description,input_schema)
                  VALUES(?,?,?,?,?::jsonb) ON CONFLICT(name) DO UPDATE SET description=excluded.description,
                  input_schema=excluded.input_schema, enabled=agent_tool.enabled AND
                  agent_tool.input_schema=excluded.input_schema AND agent_tool.description=excluded.description
                  """).params(name,code,tool.name(),Objects.toString(tool.description(),name),
                        json.valueToTree(tool.inputSchema()).toString()).update();
            }
            for(String old:db.sql("SELECT name FROM agent_tool WHERE server_code=?").param(code).query(String.class).list())
                if(!names.contains(old)) db.sql("UPDATE agent_tool SET enabled=false WHERE name=?").param(old).update();
            return names;
        }
    }

    @GetMapping("/api/admin/general/tools")
    public Object inventory() {
        return db.sql("""
            SELECT t.name,t.description,t.server_code,t.enabled,s.endpoint,s.enabled AS online,
            EXISTS(SELECT 1 FROM application_tool at JOIN ai_application a ON a.id=at.application_id
            WHERE at.tool_name=t.name AND a.code='general-assistant' AND a.tenant_key='local') AS granted
            FROM agent_tool t LEFT JOIN mcp_server s ON t.server_code=s.code ORDER BY t.name
            """).query().listOfRows();
    }

    @PostMapping("/api/admin/general/server")
    public Object toggleServer(@RequestBody Change change) {
        if(db.sql("UPDATE mcp_server SET enabled=? WHERE code=?").params(change.enabled,change.name).update()!=1) throw denied();
        return inventory();
    }

    record Change(String name,boolean enabled,boolean granted) {}
    @PostMapping("/api/admin/general/tools")
    @Transactional
    public Object update(@RequestBody Change change) {
        if(db.sql("UPDATE agent_tool SET enabled=? WHERE name=?").params(change.enabled,change.name).update()!=1) throw denied();
        if(change.granted) db.sql("INSERT INTO application_tool SELECT id,? FROM ai_application WHERE code='general-assistant' AND tenant_key='local' ON CONFLICT DO NOTHING").param(change.name).update();
        else db.sql("DELETE FROM application_tool WHERE tool_name=? AND application_id IN (SELECT id FROM ai_application WHERE code='general-assistant' AND tenant_key='local')").param(change.name).update();
        return inventory();
    }

    record Tool(String name,String remote,String endpoint,String description,JsonNode schema) {}
    List<Tool> available() {
        return db.sql("""
          SELECT t.name,t.remote_name,s.endpoint,t.description,t.input_schema::text FROM agent_tool t
          JOIN application_tool g ON t.name=g.tool_name JOIN ai_application a ON a.id=g.application_id
          LEFT JOIN mcp_server s ON t.server_code=s.code
          WHERE a.tenant_key='local' AND a.code=? AND a.enabled AND t.enabled AND (s.enabled OR t.server_code IS NULL)
          ORDER BY t.name
          """).param(RequestContext.applicationCode()).query((rs,n)->{
            try {return new Tool(rs.getString(1),rs.getString(2),rs.getString(3),rs.getString(4),json.readTree(rs.getString(5)));}
            catch(Exception e){throw denied();}
          }).list();
    }

    JsonNode execute(String name,JsonNode args,GeneralCloud cloud,CallDiagnostic diagnostic) {
        Tool tool=available().stream().filter(t->t.name.equals(name)).findFirst().orElseThrow(GeneralTools::denied);
        if(!args.isObject() || args.toString().length()>4096) throw denied();
        for(JsonNode key:tool.schema.path("required")) if(!args.hasNonNull(key.asText())) throw denied();
        args.fields().forEachRemaining(e->{
            var spec=tool.schema.path("properties").path(e.getKey());
            if(spec.isMissingNode() || ("string".equals(spec.path("type").asText()) &&
                    (!e.getValue().isTextual() || e.getValue().asText().isBlank()))) throw denied();
        });
        if(tool.endpoint==null) return diagnostic.stage("HTTP","POST",()->cloud.web(name,args));
        try(var client=diagnostic.stage("MCP","initialize",()->connect(tool.endpoint))) {
            return diagnostic.stage("MCP","tools/call",()->{
                var result=client.callTool(new McpSchema.CallToolRequest(tool.remote,json.convertValue(args,new com.fasterxml.jackson.core.type.TypeReference<Map<String,Object>>(){})));
                if(Boolean.TRUE.equals(result.isError())) throw new ApiException(502,"TOOL_ERROR","工具暂时不可用");
                return json.valueToTree(result.structuredContent()!=null?result.structuredContent():result.content());
            });
        }
    }
}
