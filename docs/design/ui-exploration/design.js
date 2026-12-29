const $=s=>document.querySelector(s),i=k=>icons[k],params=new URLSearchParams(location.search)
let style=params.get('s')||'D',chat=params.has('chat'),selected=0,empty=false,fresh=false
const data=[['极光推送','jpush-public',10,'Send','#3179db'],['MA智能营销知识库','ma',0,'Inbox','#bd7522'],['MA 消息触达','ma-channel',1,'MessagesSquare','#7954de'],['MA 用户与事件','ma-data',1,'Users','#098d89'],['MA 自动化旅程','ma-journey',2,'Workflow','#c2578e'],['MA 基础知识','ma-overview',1,'BookOpen','#4a62d7']]
const mark='<span class="mark">'+i('Layers')+'</span>',brand='<div class="brand">'+mark+'LLM Matrix</div>',status='<span class="status">已启用</span>',foot='<div class="foot">'+i('Globe')+'　公开文档</div>'
function btn(label,fn='hint()',cls='',icon=''){return '<button class="'+cls+'" onclick="'+fn+'">'+(icon?i(icon):'')+label+'</button>'}
function hint(msg='设计预览 · 此操作未连接业务服务'){if($('#toast'))$('#toast').remove();const t=document.createElement('div');t.id='toast';t.textContent=msg;document.body.append(t);setTimeout(()=>t.remove(),2200)}
function pickStyle(n){style=String.fromCharCode(n)} function render(){
document.body.className=style==='D'?(chat?'D mono-chat':'C'):style
if(!params.has('clean'))$('#review').innerHTML=['A 极简','B 现代 AI','C 企业','D A + C'].map((n,k)=>btn(n,'pickStyle('+(65+k)+');render()',style===n[0]?'sel':'')).join('')+'<span>│</span>'+btn('知识管理','chat=false;render()',!chat?'sel':'')+btn('客服对话','chat=true;render()',chat?'sel':'')+'<span>设计预览 · 示例数据 · 不写入后台</span>'
$('main').innerHTML=chat?conversation():admin()
if(!chat)drawList()
}
function tile(d){return '<span class="tile" style="--tone:'+d[4]+'">'+i(d[3])+'</span>'}
function admin(){
const nav=btn('知识库','empty=false;render()','on','Library')+btn('应用配置',undefined,'','Blocks')+btn('检索测试',undefined,'','ScanSearch')
const top=style==='A'?'<div class="bar">'+brand+'<div class="tabs">'+nav+'</div><small>知识管理台　 /　本机工作台</small></div>':'<aside>'+brand+'<small>知识管理台</small>'+nav+'<div class="foot">'+i('Columns2')+'　本机工作台</div></aside>'
return top+'<section class="workspace">'+(style==='A'?'':'<div class="bar"><span class="flex mut">知识管理台 '+i('ChevronRight')+' <b>知识库</b></span><span class="status">本机工作台</span></div>')+'<div class="content"><div class="title"><div><h1>知识库</h1><p>6 个知识库　 /　 15 份生效文档</p></div>'+btn('新建知识库',undefined,'primary','Plus')+'</div><div class="tools"><label class="search flex">'+i('Search')+'<input oninput="drawList()" placeholder="搜索名称或标识"></label><div class="grow"></div>'+btn('全部  6','empty=false;render()',empty?'':'active')+btn('空知识库  1','empty=true;selected=1;render()',empty?'active':'')+'</div><div class="split"><div class="list grow"></div><div id="panel"></div></div></div></section><dialog></dialog>'
}
function detail(){
let d=data[selected]
return '<div class="detail">'+tile(d)+'<br><h2>'+d[0]+'</h2><small>'+d[1]+'</small><hr><div class="line">状态'+status+'</div><div class="line">生效文档<b>'+d[2]+' 份</b></div><div class="line">关联应用<b>1 个</b></div><hr><p class="mut">'+(d[2]?'可进入文档列表查看来源与切片。':'暂无生效文档，可上传文件或导入网址。')+'</p>'+btn(d[2]?'查看文档':'导入文档',undefined,'primary',d[2]?'FileText':'Plus')+'</div>'
}
function hasDetailPanel(){return style==='C'||style==='D'}
function choose(k){selected=k;if(hasDetailPanel())drawList();else{$('dialog').innerHTML='<button class="close" aria-label="关闭" onclick="this.parentNode.close()">×</button>'+detail();$('dialog').showModal()}}
function drawList(){
const q=$('.search input').value.trim().toLowerCase(),matches=data.filter(d=>(!empty||!d[2])&&(d[0]+d[1]).toLowerCase().includes(q))
if(matches.length&&!matches.includes(data[selected]))selected=data.indexOf(matches[0])
$('.list').innerHTML=!matches.length?'<p class="note">没有匹配的知识库</p>':(style==='B'?'':'<div class="row head"><span>知识库名称</span><span>生效文档</span><span>关联应用</span><span>状态</span><span></span></div>')+matches.map(d=>{
const k=data.indexOf(d),count=d[2]?d[2]+' 份文档':'<span class="link">导入首份文档</span>',meta='<small>'+d[1]+'</small>'
return style==='B'?btn('<div class="line">'+tile(d)+status+'</div><h3>'+d[0]+'</h3>'+meta+'<div class="line"><span>'+count+'　<span class="mut">·　1 个应用</span></span>'+i('ArrowRight')+'</div>','choose('+k+')','card'):btn('<span class="flex">'+tile(d)+'<span><b>'+d[0]+'</b><br>'+meta+'</span></span><span>'+count+'</span><span>1 个</span>'+status+i('ChevronRight'),'choose('+k+')','row '+(selected===k?'chosen':''))
}).join('')
$('#panel').innerHTML=hasDetailPanel()&&matches.length?detail():''
}
const source='<a class="source" target="_blank" rel="noopener" href="https://www.engagelab.com/zh_CN/docs/marketing-automation/Product-Overview"><span class="tile" style="--tone:#5653d8">'+i('BookOpen')+'</span><span><b>产品概述</b><br><small>EngageLab MA · 官方文档</small></span>'+i('ArrowUpRight')+'</a>'
const steps='<div class="steps">'+['问题解析','授权检索','结果筛选','证据核验','回答生成','引用检查'].map(x=>'<div>'+i('Check')+'　'+x+'</div>').join('')+'</div>'
function fill(n){$('textarea').value=['MA 是什么？','什么是自动化旅程？','MA 支持哪些触达渠道？'][n];$('textarea').focus()}
function submit(){if($('textarea').value.replace(/\s|[？?]/g,'').toLowerCase()==='ma是什么'){fresh=false;render()}else hint('交互样稿仅预置了「MA 是什么？」')}
function agenda(){
return '<div class="bar">'+brand+'<div class="grow"></div>'+btn('EngageLab MA 客服','fresh=true;render()','on','Sparkles')+btn('极光推送客服',undefined,'','Send')+'<div class="grow"></div>'+btn('最近 · MA 是什么？','fresh=false;render()','','Clock3')+btn('新会话','fresh=true;render()','primary','Plus')+'</div>'
}
function conversation(){
let c=style==='C',a=style==='A'
const nav='<aside>'+brand+'<br>'+btn('新会话','fresh=true;render()',a?'btn':'primary','Plus')+'<small>智能体</small>'+btn('EngageLab MA 客服','fresh=true;render()','on','Sparkles')+btn('极光推送客服',undefined,'','Send')+'<small>最近会话</small>'+btn('MA 是什么？','fresh=false;render()',fresh?'':'on','MessageSquare')+'<div class="foot">'+i('Clock3')+'　历史仅限此浏览器</div></aside>'
const follow='<div class="follow">'+(fresh?btn('MA 是什么？','fill(0)'):'')+btn('什么是自动化旅程？','fill(1)')+btn('MA 支持哪些触达渠道？','fill(2)')+'</div>'
const body=fresh?'<div class="welcome">'+mark+'<h1>想了解 MA 的哪些功能？</h1>'+follow+'</div>':(style==='D'?'<h1 class="me">MA 是什么？</h1>':'<div class="me">MA 是什么？</div>')+'<div class="flex">'+mark+'<b>EngageLab MA 客服</b></div><div class="answer">'+(c?'':'<details><summary>'+i('CheckCircle2')+' 已完成 6 个步骤 · 1.5 秒 '+i('ChevronDown')+'</summary>'+steps+'</details>')+'<p><b>MA</b> 是 Marketing Automation 的简称，中文称为<b>营销自动化</b>。</p><p>EngageLab Automation 是一个全渠道营销自动化平台。你可以设计个性化的用户旅程，通过多种渠道触达用户，再根据数据洞察持续优化营销策略。<sup><a href="https://www.engagelab.com/zh_CN/docs/marketing-automation/Product-Overview" target="_blank" rel="noopener">1</a></sup></p>'+(c?'':source)+follow+'</div>'
return (a?agenda():nav)+'<div class="room"><div class="bar"><span class="flex"><b>'+(fresh?'新会话':'MA 是什么？')+'</b></span><small>EngageLab MA　 /　 公开文档问答</small></div><div class="thread"><div class="chatbox">'+body+'</div></div><div class="bottom"><div class="compose"><textarea placeholder="向 MA 客服提问…" onkeydown="if(event.key===&quot;Enter&quot;&&!event.shiftKey&&!event.isComposing){event.preventDefault();submit()}"></textarea><div class="send"><small>'+i('BookOpen')+'　MA 产品文档</small><button aria-label="发送" class="primary" onclick="submit()">'+i('ArrowUp')+'</button></div></div><small>请勿输入敏感信息，回答请以官方文档为准</small></div></div>'+(c&&!fresh?'<section><h3>引用来源 · 1</h3>'+source+'<br><br><h3>处理记录</h3><p class="note">已完成 · 1.5 秒</p>'+steps+'</section>':'')
}
render()
