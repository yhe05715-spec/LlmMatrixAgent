package io.llmmatrix.agent.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** One restricted official dsh process per turn. Only Java owns credentials and the canonical transcript. */
@Component
final class DeepSeekHarnessRuntime implements AgentRuntime {
    static final Set<String> SAFE = Set.of("get_weather","web_search","web_fetch");
    private final ObjectMapper json;
    private final Path home;

    DeepSeekHarnessRuntime(ObjectMapper json, @Value("${MATRIX_DSH_HOME:}") String directory) {
        this.json=json;
        this.home=directory.isBlank()?null:Path.of(directory).toAbsolutePath().normalize();
    }

    private Path node(){return home.resolve("node_modules/node-win-x64/bin/node.exe");}

    boolean available(){
        return home!=null && Files.isRegularFile(node()) && Files.isRegularFile(home.resolve("worker.mjs"))
                && Files.isRegularFile(home.resolve("node_modules/@deepseek-ai/dsh-agent-loop/lib/index.js"));
    }

    private static void require(boolean condition) {
        if(!condition) throw new IllegalStateException("Invalid dsh exchange");
    }

    @Override
    public ObjectNode run(ArrayNode messages, BiFunction<String,ObjectNode,ObjectNode> platform, Consumer<String> progress){
        require(available());
        var allowed=json.createArrayNode();
        for(var name:platform.apply("catalog",json.createObjectNode()).path("names")){
            if(SAFE.contains(name.asText())) allowed.add(name);
        }
        var builder=new ProcessBuilder(node().toString(),"--permission","--allow-fs-read=.",
                "--max-old-space-size=128","worker.mjs").directory(home.toFile())
                .redirectError(ProcessBuilder.Redirect.DISCARD);
        builder.environment().clear();
        String systemRoot=System.getenv("SystemRoot");
        if(systemRoot!=null) builder.environment().put("SystemRoot",systemRoot);
        try {
            Process process=builder.start();
            Thread watchdog=Thread.startVirtualThread(()->{
                try {if(!process.waitFor(120,TimeUnit.SECONDS)) process.destroyForcibly();}
                catch(InterruptedException e){Thread.currentThread().interrupt();}
            });
            try(var reader=process.inputReader(StandardCharsets.UTF_8);
                var writer=process.outputWriter(StandardCharsets.UTF_8)){
                var turn=new Exchange(messages,allowed,platform,progress);
                send(writer,json.createObjectNode().put("question",messages.get(messages.size()-1).path("content").asText())
                        .set("allowed",allowed));
                var ready=read(reader);
                require(ready.path("kind").asText().equals("ready") && ready.path("version").asText().equals("0.4.0-rc.1"));
                progress.accept("官方 DeepSeek Harness · "+ready.path("version").asText());
                for(;;){
                    JsonNode frame=read(reader);
                    switch(frame.path("kind").asText()){
                        case "model" -> send(writer,turn.model(frame));
                        case "tool" -> send(writer,turn.execute(frame));
                        case "done" -> {
                            require(turn.answer.has("answer") && frame.path("rounds").asInt()==turn.rounds);
                            require(process.waitFor(3,TimeUnit.SECONDS) && process.exitValue()==0);
                            return turn.answer;
                        }
                        default -> throw new IllegalStateException("dsh failed");
                    }
                }
            } finally {
                watchdog.interrupt();
                if(process.isAlive()) process.destroyForcibly();
            }
        } catch(InterruptedException e){
            Thread.currentThread().interrupt();
            throw new IllegalStateException("dsh interrupted");
        } catch(IOException e){throw new IllegalStateException("dsh unavailable");}
    }

    private void send(BufferedWriter writer,JsonNode data)throws IOException {
        writer.write(json.writeValueAsString(data));
        writer.newLine();
        writer.flush();
    }

    private JsonNode read(BufferedReader reader)throws IOException {
        StringBuilder line=new StringBuilder();
        while(line.length()<32000){
            int c=reader.read();
            if(c<0) throw new EOFException();
            if(c=='\n') return json.readTree(line.toString());
            line.append((char)c);
        }
        throw new IOException("Frame too large");
    }

    final class Exchange {
        final ArrayNode messages,allowed,observed=json.createArrayNode();
        final ObjectNode answer=json.createObjectNode().put("status","ANSWERED");
        final ArrayNode sources=answer.putArray("sources");
        final Set<String> links=new HashSet<>(),ids=new HashSet<>();
        final Deque<JsonNode> pending=new ArrayDeque<>();
        final BiFunction<String,ObjectNode,ObjectNode> platform;
        final Consumer<String> progress;
        int rounds;

        Exchange(ArrayNode messages,ArrayNode allowed,BiFunction<String,ObjectNode,ObjectNode> platform,Consumer<String> progress){
            this.messages=messages;
            this.allowed=allowed;
            this.platform=platform;
            this.progress=progress;
            answer.putArray("citations");
        }

        ObjectNode model(JsonNode frame) {
            require(pending.isEmpty() && !answer.has("answer") && observed.equals(frame.path("observed")) && ++rounds<=8);
            progress.accept("dsh 模型调用 · "+rounds);
            var request=json.createObjectNode().put("runtime","dsh");
            request.set("allowed",allowed);
            request.set("messages",messages);
            var response=platform.apply("model",request);
            var message=json.createObjectNode().put("role","assistant");
            if(response.path("tool_calls").isEmpty()){
                String text=response.path("content").asText("");
                require(!text.isBlank());
                message.put("content",text);
                answer.put("answer",text);
            }else{
                var calls=message.putArray("tool_calls");
                for(var tool:response.path("tool_calls")){
                    var fn=tool.path("function");
                    String id=tool.path("id").asText();
                    require(!id.isBlank() && ids.add(id) && ids.size()<=12
                            && SAFE.contains(fn.path("name").asText()) && allowedContains(fn.get("name"))
                            && fn.path("arguments").asText().length()<=4096);
                    calls.add(tool);
                    pending.add(tool);
                }
                messages.add(message);
            }
            return message;
        }

        boolean allowedContains(JsonNode name){
            for(var n:allowed) if(n.equals(name)) return true;
            return false;
        }

        final Set<String> attempts=new HashSet<>();
        JsonNode execute(JsonNode frame)throws IOException {
            var call=pending.removeFirst();
            var fn=call.path("function");
            String name=fn.path("name").asText(),id=call.path("id").asText();
            var args=json.readTree(fn.path("arguments").asText());
            require(name.equals(frame.path("name").asText()) && id.equals(frame.path("id").asText())
                    && args.isObject() && args.equals(frame.path("args")) && attempts.add(name+args));
            progress.accept("dsh 调用工具 · "+name);
            String url=args.path("url").asText();
            JsonNode result;
            if(name.equals("web_fetch") && !links.contains(url)){
                result=json.createObjectNode().put("error","只能阅读当前轮次搜索结果中的公开 HTTPS 来源");
            }else{
                var body=json.createObjectNode().put("name",name).put("callId",id);
                body.set("arguments",args);
                result=platform.apply("tool",body).path("result");
                require(!result.isMissingNode());
                if(name.equals("web_search")) for(var row:result){
                    String link=row.path("url").asText();
                    if(link.startsWith("https://")) links.add(link);
                }
                if(name.equals("web_fetch") && result.hasNonNull("content")){
                    sources.addObject().put("title",result.path("title").asText()).put("url",url);
                    ((ObjectNode)result).put("sourceNumber",sources.size());
                }
                if(name.equals("get_weather") && !result.has("error")) answer.set("weather",result);
            }
            require(result.toString().length()<=16000);
            messages.addObject().put("role","tool").put("tool_call_id",id).put("content",result.toString());
            observed.add(id);
            progress.accept((result.has("error")?"工具未取得结果 · ":"工具完成 · ")+name);
            return result;
        }
    }
}
