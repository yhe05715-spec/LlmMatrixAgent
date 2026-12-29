import MarkdownIt from 'markdown-it'
import { h, type VNode, type VNodeProps } from 'vue'

const markdown = new MarkdownIt({ html: false, linkify: false, breaks: true })
  .disable(['link', 'image', 'autolink', 'reference', 'table'])

markdown.inline.ruler.before('text', 'citation', (state, silent) => {
  const match = /^\[([1-9][0-9]{0,5})\]/.exec(state.src.slice(state.pos, state.pos + 8))
  if (!match) return false
  if (!silent) state.push('citation', '', 0).content = match[1]
  state.pos += match[0].length
  return true
})

const tags: Readonly<Record<string, string>> = {
  paragraph_open: 'p',
  heading_open: 'h3',
  bullet_list_open: 'ul',
  ordered_list_open: 'ol',
  list_item_open: 'li',
  blockquote_open: 'blockquote',
  strong_open: 'strong',
  em_open: 'em',
  s_open: 's',
}

type Token = ReturnType<typeof markdown.parse>[number]
type Content = string | VNode
type RenderCitation = (number: number) => Content
interface Container {
  tag: string
  props?: VNodeProps & { start?: number }
  children: Content[]
}

function renderTokens(tokens: Token[], renderCitation: RenderCitation): Content[] {
  const root: Container = { tag: '', children: [] }
  const stack = [root]
  for (const token of tokens) {
    const parent = stack.at(-1)!
    if (token.hidden) continue
    if (token.nesting < 0) {
      const child = stack.pop()
      if (child) stack.at(-1)?.children.push(h(child.tag, child.props, child.children))
      continue
    }
    const tag = tags[token.type]
    if (tag) {
      const start = token.type === 'ordered_list_open' ? token.attrGet('start') : null
      stack.push({ tag, props: start ? { start: Number(start) } : undefined, children: [] })
      continue
    }
    switch (token.type) {
      case 'inline':
        parent.children.push(...renderTokens(token.children ?? [], renderCitation))
        break
      case 'text':
        parent.children.push(token.content)
        break
      case 'citation':
        parent.children.push(renderCitation(Number(token.content)))
        break
      case 'softbreak':
      case 'hardbreak':
        parent.children.push(h('br'))
        break
      case 'code_inline':
        parent.children.push(h('code', token.content))
        break
      case 'fence':
      case 'code_block':
        parent.children.push(h('pre', [h('code', token.content)]))
        break
      case 'hr':
        parent.children.push(h('hr'))
        break
    }
  }
  return root.children
}

export function renderAnswer(text: string, renderCitation: RenderCitation) {
  return renderTokens(markdown.parse(text, {}), renderCitation)
}
