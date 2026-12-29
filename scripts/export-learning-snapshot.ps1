#Requires -Version 7.4
[CmdletBinding(DefaultParameterSetName='Trace')]
param(
    [Parameter(Mandatory,ParameterSetName='Trace')][guid]$TraceId,
    [Parameter(Mandatory,ParameterSetName='Job')][guid]$JobId,
    [Parameter(Mandatory,ParameterSetName='Schema')][switch]$Schema,
    [ValidateSet('dev','test')][string]$Database = 'test',
    [string]$PsqlPath
)

$ErrorActionPreference = 'Stop'
$repo = Split-Path $PSScriptRoot -Parent
if (!$PsqlPath) {
    $command = Get-Command psql.exe -ErrorAction SilentlyContinue
    $PsqlPath = if ($command) { $command.Source } else { 'D:/PostgreSQL/18/bin/psql.exe' }
}
if (!(Test-Path -LiteralPath $PsqlPath -PathType Leaf)) {
    throw '找不到 psql.exe，请通过 -PsqlPath 指定本机客户端。'
}
$store = Import-Clixml -LiteralPath (Join-Path $repo '.local/secrets.xml')
$secret = $store[$Database.ToUpperInvariant() + '_PASSWORD']
if (!$secret) { throw '该数据库缺少本地项目连接配置。' }

$calls = @'
SELECT coalesce(jsonb_agg(jsonb_build_object(
    'purpose', purpose, 'model', split_part(model, '@', 1), 'status', status, 'latency_ms', latency_ms,
    'input_tokens', input_tokens, 'output_tokens', output_tokens) ORDER BY created_at, id), '[]'::jsonb)
FROM matrix.model_call_log
'@
switch ($PSCmdlet.ParameterSetName) {
    'Trace' {
        $selector = $TraceId
        $query = @"
SELECT jsonb_build_object('kind','trace', 'id', :'selector',
    'runs', (SELECT coalesce(jsonb_agg(jsonb_build_object(
        'state',r.state, 'revision',r.revision, 'elapsed_ms',round(extract(epoch FROM r.finished_at-r.started_at)*1000),
        'answer_status',r.payload->'answer'->>'status',
        'citation_count',jsonb_array_length(r.payload->'answer'->'citations'),
        'stages', (SELECT coalesce(jsonb_agg(jsonb_build_object('stage',step.value->>'stage',
            'elapsed_ms',step.value->'elapsedMs',
            'has_retrieval_query',coalesce(length(step.value->>'query')>0,false),
            'hit_count',coalesce(jsonb_array_length(step.value->'hits'),0)) ORDER BY step.ordinality),'[]'::jsonb)
            FROM jsonb_array_elements(r.payload->'progress') WITH ORDINALITY AS step),
        'current_memory_slot_names', CASE WHEN r.payload IS NOT NULL AND t.id IS NOT NULL
            THEN ARRAY(SELECT jsonb_object_keys(t.memory->'slots')) END)
        ORDER BY r.started_at), '[]'::jsonb)
        FROM matrix.harness_run r LEFT JOIN matrix.harness_thread t ON t.id=r.thread_id
        WHERE r.trace_id=:'selector'),
    'model_calls', ($calls WHERE trace_id=:'selector'));
"@
    }
    'Job' {
        $selector = $JobId
        $query = @"
SELECT jsonb_build_object('kind','job', 'id', :'selector',
    'job', (SELECT jsonb_build_object(
        'status',j.status, 'attempt',j.attempt, 'expected_revision',j.expected_revision,
        'document_revision',d.revision, 'version_no',v.version_no, 'error_code',j.error_code,
        'version_is_active',coalesce(d.active_version_id=v.id,false), 'is_offline',d.offline_at IS NOT NULL,
        'chunk_count',(SELECT count(*) FROM matrix.knowledge_chunk c WHERE c.version_id=v.id),
        'vector_dimensions',(SELECT vector_dims(c.embedding) FROM matrix.knowledge_chunk c WHERE c.version_id=v.id LIMIT 1))
        FROM matrix.knowledge_ingestion_job j
        JOIN matrix.knowledge_document_version v ON v.id=j.version_id
        JOIN matrix.knowledge_document d ON d.id=v.document_id
        WHERE j.id=:'selector'::uuid),
    'model_calls', ($calls WHERE job_id=:'selector'::uuid));
"@
    }
    'Schema' {
        $selector = ''
        $query = @'
SELECT jsonb_agg(jsonb_build_object(
    'name', t.relname,
    'columns', (SELECT jsonb_agg(jsonb_build_object(
        'name',a.attname, 'type',format_type(a.atttypid,a.atttypmod), 'notNull',a.attnotnull)
        ORDER BY a.attnum) FROM pg_attribute a
        WHERE a.attrelid=t.oid AND a.attnum>0 AND NOT a.attisdropped),
    'keys', (SELECT coalesce(jsonb_agg(jsonb_build_object(
        'type',k.contype, 'definition',pg_get_constraintdef(k.oid)) ORDER BY k.contype,k.conname), '[]'::jsonb)
        FROM pg_constraint k WHERE k.conrelid=t.oid AND k.contype IN ('p','f','u')),
    'references', (SELECT coalesce(jsonb_agg(DISTINCT ref.relname),'[]'::jsonb)
        FROM pg_constraint k JOIN pg_class ref ON ref.oid=k.confrelid WHERE k.conrelid=t.oid AND k.contype='f')
    ) ORDER BY t.relname)
FROM pg_class t JOIN pg_namespace n ON n.oid=t.relnamespace
WHERE n.nspname='matrix' AND t.relkind='r';
'@
    }
}

$environmentNames = 'PGPASSWORD','PGCLIENTENCODING','PGOPTIONS','PGCONNECT_TIMEOUT'
$savedEnvironment = @{}
foreach ($name in $environmentNames) {
    $savedEnvironment[$name] = [Environment]::GetEnvironmentVariable($name, 'Process')
}
$savedEncoding = [Console]::OutputEncoding
try {
    [Console]::OutputEncoding = [Text.UTF8Encoding]::new($false)
    $env:PGPASSWORD = [Net.NetworkCredential]::new('', $secret).Password
    $env:PGCLIENTENCODING = 'UTF8'
    $env:PGOPTIONS = '-c default_transaction_read_only=on -c statement_timeout=5000 -c search_path=matrix,public'
    $env:PGCONNECT_TIMEOUT = '5'
    $connection = @('-X','-w','-q','-A','-t','-h','127.0.0.1','-p','5432',
        '-U', ('matrix_' + $Database + '_app'), '-d', "llm_matrix_$Database", '-v','ON_ERROR_STOP=1','-v',"selector=$selector")
    $output = $query | & $PsqlPath @connection
    if ($LASTEXITCODE -ne 0 -or !$output) { throw '本地数据库查询失败。' }
    $snapshot = $output | ConvertFrom-Json -NoEnumerate
    if ($Schema) { ConvertTo-Json -InputObject $snapshot -Depth 10 }
    else {
        $snapshot | Add-Member -NotePropertyName 'source' -NotePropertyValue 'local-postgres'
        $snapshot | Add-Member -NotePropertyName 'captured_at' -NotePropertyValue ([DateTimeOffset]::UtcNow.ToString('o'))
        $snapshot | ConvertTo-Json -Depth 10
    }
} finally {
    foreach ($name in $environmentNames) {
        [Environment]::SetEnvironmentVariable($name, $savedEnvironment[$name], 'Process')
    }
    [Console]::OutputEncoding = $savedEncoding
}
