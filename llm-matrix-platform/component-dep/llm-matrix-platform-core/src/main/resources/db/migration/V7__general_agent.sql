INSERT INTO ai_application(id,tenant_key,code,name) VALUES
(gen_random_uuid(),'local','general-assistant','通用助手');

CREATE TABLE mcp_server (
 code text PRIMARY KEY, endpoint text NOT NULL UNIQUE, enabled boolean NOT NULL DEFAULT true
);
CREATE TABLE agent_tool (
 name text PRIMARY KEY, server_code text REFERENCES mcp_server(code),
 remote_name text NOT NULL, description text NOT NULL, input_schema jsonb NOT NULL,
 enabled boolean NOT NULL DEFAULT false
);
CREATE TABLE application_tool (
 application_id uuid REFERENCES ai_application(id), tool_name text REFERENCES agent_tool(name),
 PRIMARY KEY(application_id,tool_name)
);
CREATE TABLE harness_tool_execution (
 id uuid PRIMARY KEY DEFAULT gen_random_uuid(), run_id uuid NOT NULL REFERENCES harness_run(run_id) ON DELETE CASCADE,
 tool_name text NOT NULL, call_id text NOT NULL, status text NOT NULL, latency_ms bigint,
 created_at timestamptz NOT NULL DEFAULT now(), UNIQUE(run_id,call_id)
);
CREATE TABLE harness_attachment (
 id uuid PRIMARY KEY DEFAULT gen_random_uuid(), owner_key uuid NOT NULL,
 thread_id uuid NOT NULL REFERENCES harness_thread(id) ON DELETE CASCADE,
 mime text NOT NULL, data bytea NOT NULL CHECK(octet_length(data)<=2097152), created_at timestamptz DEFAULT now()
);
INSERT INTO mcp_server VALUES ('weather','http://127.0.0.1:8091/mcp',true);
INSERT INTO agent_tool VALUES
('get_weather','weather','get_weather','查询城市实时天气或三天预报，日期使用 now/today/tomorrow/day_after_tomorrow。','{"type":"object","properties":{"city":{"type":"string"},"date":{"type":"string"}},"required":["city"],"additionalProperties":false}',true),
('web_search',null,'web_search','搜索公开互联网资料，获取候选网页。','{"type":"object","properties":{"query":{"type":"string"}},"required":["query"],"additionalProperties":false}',true),
('web_fetch',null,'web_fetch','阅读搜索结果中的公开网页原文。','{"type":"object","properties":{"url":{"type":"string"}},"required":["url"],"additionalProperties":false}',true);
INSERT INTO application_tool SELECT id,t.name FROM ai_application CROSS JOIN agent_tool t WHERE code='general-assistant' AND tenant_key='local';
