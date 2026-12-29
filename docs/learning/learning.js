const content = document.querySelector('#content');
const schemas = new Map(window.learningSchema.map(table => [table.name, table]));
const flowState = { query: { step: 0, alternate: false }, ingestion: { step: 0, alternate: false } };

function element(tag, text, className) {
  const node = document.createElement(tag);
  if (text != null) node.textContent = text;
  if (className) node.className = className;
  return node;
}

function link(text, href) {
  const anchor = element('a', text);
  anchor.href = href;
  return anchor;
}

function action(text, handler, pressed) {
  const button = element('button', text);
  button.type = 'button';
  if (pressed !== undefined) button.setAttribute('aria-pressed', String(pressed));
  button.addEventListener('click', handler);
  return button;
}

function heading(title, description) {
  const header = element('header', null, 'section-head');
  header.append(element('h2', title), element('p', description));
  content.append(header);
}

function gridTable(headings, rows) {
  const scroll = element('div', null, 'scroll');
  const table = element('table');
  const head = table.createTHead().insertRow();
  for (const title of headings) {
    const cell = element('th', title);
    cell.scope = 'col';
    head.append(cell);
  }
  const body = table.createTBody();
  for (const row of rows) {
    const tr = body.insertRow();
    for (const value of row) tr.insertCell().textContent = value ?? '—';
  }
  scroll.append(table);
  return scroll;
}

function showFlow(mode) {
  const scenario = scenarios[mode];
  const state = flowState[mode];
  heading(scenario.title, scenario.intro);
  const switches = element('div', null, 'switches');
  const stepList = element('nav', null, 'step-list');
  stepList.setAttribute('aria-label', '执行步骤');
  const detail = element('article', null, 'panel');
  const split = element('div', null, 'split');
  split.append(stepList, detail);
  content.append(switches, split);
  const variants = scenario.comparison.map((label, index) => {
    const button = action(label, () => { state.alternate = index === 1; update(); });
    switches.append(button);
    return button;
  });
  const steps = scenario.steps.map((step, index) => {
    const button = action(null, () => { state.step = index; update(); });
    button.append(element('span', index + 1, 'step-number'), element('span', step.name));
    stepList.append(button);
    return button;
  });

  function update() {
    const step = scenario.steps[state.step];
    variants.forEach((button, index) => button.setAttribute('aria-pressed', String(state.alternate === (index === 1))));
    steps.forEach((button, index) => button.setAttribute('aria-pressed', String(state.step === index)));
    const changed = state.alternate && step.before;
    detail.replaceChildren(
      element('h3', step.name),
      element('p', changed ? step.before : step.action),
      element('h4', '数据示意'),
      element('pre', JSON.stringify(changed ? step.beforeData : step.data, null, 2))
    );
    if (!changed && state.alternate) detail.append(element('p', '这个阶段在对照案例中经过同类操作。', 'quiet'));
    const tables = element('div', null, 'links');
    for (const name of step.tables) tables.append(link(name, '#tables/' + name));
    const sources = element('div', null, 'links');
    for (const path of step.code) sources.append(link(path, sourceLinks[path]));
    detail.append(element('h4', '相关数据表'), tables, element('h4', 'Java 源码'), sources);
  }
  update();

  const measured = element('section', null, 'panel readout');
  if (mode === 'query') {
    measured.append(element('h3', '实测模型调用'),
      gridTable(['调用阶段', '模型', '耗时'], measuredCalls),
      element('p', '单次请求记录。逐步示意中的会话标识经过简化。', 'quiet'),
      link('008 实测证据', scenario.reference));
  } else {
    measured.append(element('h3', '真实入库快照'),
      gridTable(['任务结果', '版本', '切片', '向量维度', '向量化调用耗时'],
        [['SUCCEEDED', 'v1 · 已生效', 15, 1024, '30,035 ms']]),
      element('p', 'MA 自动化旅程库的一条本地任务。耗时来自模型调用记录。', 'quiet'));
  }
  measured.append(element('p', scenario.exercise, 'note'));
  content.append(measured);
}

function showTables(requestedName) {
  heading('数据模型', '本地 PostgreSQL matrix schema 快照，包含 11 张业务表和 1 张 Flyway 表。点击关系可继续查看对应表。');
  const sidebar = element('div', null, 'panel');
  const label = element('label', '按表名或字段搜索');
  label.htmlFor = 'table-search';
  const search = element('input');
  search.id = 'table-search';
  search.type = 'search';
  const picker = element('div', null, 'model-picker');
  sidebar.append(label, search, picker);
  const detail = element('article', null, 'panel');
  const split = element('div', null, 'split');
  split.append(sidebar, detail);
  content.append(split);

  const names = Object.assign({}, ...Object.values(tableGroups));
  const selected = schemas.has(requestedName) ? requestedName : 'knowledge_document';
  function fillPicker() {
    picker.replaceChildren();
    const term = search.value.trim().toLowerCase();
    let matches = 0;
    for (const [group, tables] of Object.entries(tableGroups)) {
      const filtered = Object.keys(tables).filter(name => {
        const row = schemas.get(name);
        return name.includes(term) || tables[name].includes(term) ||
          row?.columns.some(column => column.name.includes(term));
      });
      if (!filtered.length) continue;
      matches += filtered.length;
      picker.append(element('h4', group));
      for (const name of filtered) {
        const button = action(name, () => { location.hash = 'tables/' + name; }, name === selected);
        picker.append(button);
      }
    }
    if (!matches) picker.append(element('p', '没有匹配表。', 'quiet'));
  }
  search.addEventListener('input', fillPicker);
  fillPicker();
  const table = schemas.get(selected);
  detail.append(element('h3', selected), element('p', names[selected]),
    element('h4', '字段'),
    gridTable(['字段', 'PostgreSQL 类型', '允许 NULL'],
      table.columns.map(column => [column.name, column.type, column.notNull ? '否' : '是'])));
  const relationships = new Set([...table.references,
    ...Array.from(schemas.values()).filter(target => target.references.includes(selected)).map(target => target.name)]);
  detail.append(element('h4', '主键、外键和唯一约束', 'readout'));
  if (table.keys.length) {
    detail.append(gridTable(['类型', '约束定义'], table.keys.map(key => [
      { p: '主键', f: '外键', u: '唯一' }[key.type], key.definition,
    ])));
  } else detail.append(element('p', '当前快照中无对应约束。', 'quiet'));
  detail.append(element('h4', '外键相连的表', 'readout'));
  const relationshipsList = element('div', null, 'links');
  for (const name of relationships) relationshipsList.append(link(name, '#tables/' + name));
  if (!relationships.size) relationshipsList.append(element('span', '无直接外键', 'quiet'));
  detail.append(relationshipsList);
  if (selected === 'harness_run' || selected === 'model_call_log') {
    detail.append(element('p', '问答运行与模型调用可按 trace_id 对照，这个字段关联由应用维护。', 'note'));
  }
}

function showSnapshot() {
  heading('本地诊断', '按页面关联号或入库任务编号，用本地 PowerShell 只读导出 JSON，再导入查看。');
  const panel = element('section', null, 'panel');
  const command = element('pre', 'pwsh -File scripts/export-learning-snapshot.ps1 -TraceId YOUR_TRACE_UUID > .local/trace.json\n' +
    'pwsh -File scripts/export-learning-snapshot.ps1 -JobId YOUR_JOB_UUID > .local/job.json');
  const label = element('label', '选择快照 JSON');
  label.htmlFor = 'snapshot-file';
  const input = element('input');
  input.id = 'snapshot-file';
  input.type = 'file';
  input.accept = '.json,application/json';
  const output = element('section');
  const notice = element('p');
  notice.setAttribute('role', 'status');
  panel.append(command, label, input, notice, output);
  content.append(panel);
  input.addEventListener('change', async () => {
    const file = input.files[0];
    output.replaceChildren();
    notice.textContent = '';
    if (!file) return;
    try {
      if (file.size > 1024 * 1024) throw new Error('文件超过 1 MB。');
      const data = JSON.parse((await file.text()).replace(/^\uFEFF/, ''));
      if (input.files[0] !== file) return;
      if (!data || !['trace', 'job'].includes(data.kind) || data.source !== 'local-postgres' ||
          typeof data.id !== 'string' || !Array.isArray(data.model_calls) ||
          (data.kind === 'trace' && !Array.isArray(data.runs))) {
        throw new Error('请选择由本地查询脚本生成的快照。');
      }
      renderSnapshot(data, output);
      notice.textContent = '已读取 · ' + data.id;
    } catch (error) {
      if (input.files[0] === file) notice.textContent = '无法导入 · ' + error.message;
    }
  });
}

function renderSnapshot(data, output) {
  if (data.kind === 'trace') {
    output.append(element('h3', '问答运行'));
    if (data.runs.length) {
      output.append(gridTable(['运行状态', '版本', '耗时 ms', '回答状态', '引用数'],
        data.runs.map(run => [run.state, run.revision, run.elapsed_ms, run.answer_status, run.citation_count])));
      for (const run of data.runs) {
        if (!run.stages?.length) continue;
        output.append(element('h4', '执行阶段', 'readout'),
          gridTable(['阶段', '累计耗时 ms', '有检索词', '记录的命中数'],
            run.stages.map(stage => typeof stage === 'string' ? [stage, null, null, null] :
              [stage.stage, stage.elapsed_ms, stage.has_retrieval_query ? '是' : '否', stage.hit_count])));
      }
    } else output.append(element('p', '这个关联号没有可见的 Harness 执行记录。', 'quiet'));
    const slots = data.runs.flatMap(run => run.current_memory_slot_names ?? []);
    if (slots.length) output.append(element('p', '导出时的会话记忆字段 · ' + [...new Set(slots)].join('、')));
    output.append(element('p', '历史清理后可能只剩状态和耗时。会话记忆字段来自导出时的当前版本。', 'note'));
  } else {
    output.append(element('h3', '入库任务'));
    if (data.job) output.append(gridTable(['字段', '值'], Object.entries(data.job).map(([name, value]) => [name, value ?? '—'])));
    else output.append(element('p', '没有找到该任务。请核对任务编号和数据库。', 'quiet'));
  }
  output.append(element('h3', '模型调用', 'readout'));
  if (data.model_calls.length) output.append(gridTable(['用途', '模型', '状态', '耗时 ms', '输入 Token', '输出 Token'],
    data.model_calls.map(call => [call.purpose, call.model, call.status, call.latency_ms, call.input_tokens, call.output_tokens])));
  else output.append(element('p', '这个编号没有模型调用记录。', 'quiet'));
}

function route() {
  const [requested, item] = location.hash.slice(1).split('/');
  const mode = ['query', 'ingestion', 'tables', 'snapshot'].includes(requested) ? requested : 'query';
  for (const tab of document.querySelectorAll('.tabs a')) {
    if (tab.hash === '#' + mode) tab.setAttribute('aria-current', 'page');
    else tab.removeAttribute('aria-current');
  }
  content.replaceChildren();
  if (mode === 'tables') showTables(item);
  else if (mode === 'snapshot') showSnapshot();
  else showFlow(mode);
}

window.addEventListener('hashchange', route);
route();
