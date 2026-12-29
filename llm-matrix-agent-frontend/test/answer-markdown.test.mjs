import { test } from 'node:test'
import assert from 'node:assert/strict'
import { h } from 'vue'
import { renderToString } from 'vue/server-renderer'
import { renderAnswer } from '../src/components/answerMarkdown.ts'
import { demoPath, embedPath, isPage } from '../src/routes.ts'

test('Markdown renders paragraphs, numbered steps and code with citations only outside code', async () => {
  const answer = [
    'Configure the journey. [2]', '', '3. Add the trigger. [1]', '4. Set an audience.', '',
    '~~~json', '{"source":"[2]"}', '~~~', '', 'Run `test [1]`.',
  ].join('\n')
  const html = await renderToString(h('div', renderAnswer(answer, number =>
    h('button', { type: 'button' }, '[' + number + ']'))))
  assert.match(html, /<p>Configure the journey\. <button type="button">\[2\]<\/button><\/p>/)
  assert.match(html, /<ol start="3"><li>Add the trigger\. <button type="button">\[1\]<\/button><\/li><li>Set an audience\.<\/li><\/ol>/)
  assert.match(html, /<pre><code>.*\[2\].*\n<\/code><\/pre>/)
  assert.match(html, /<code>test \[1\]<\/code>/)
  assert.equal(html.match(/<button/g).length, 2)
})

test('model output cannot create HTML, arbitrary hyperlinks, images or unrecognized citation controls', async () => {
  const answer = [
    '<script>/* raw script text */</script>', '', '<img src="example.png">', '',
    '[external](https://example.invalid)', '![hidden](https://example.invalid/img.png)',
    '<https://example.invalid>', '[99] is missing.', '',
  ].join('\n')
  const html = await renderToString(h('div', renderAnswer(answer, () => '')))
  assert.doesNotMatch(html, /<(script|a|img|button)\b/)
  assert.match(html, /&lt;script&gt;/)
  assert.match(html, /&lt;img src=/)
  assert.doesNotMatch(html, /\[99\]/)
})

test('the MA pages have exact paths and trailing slash aliases', () => {
  assert.equal(isPage('/demo/ma', demoPath), true)
  assert.equal(isPage('/embed/ma/', embedPath), true)
  assert.equal(isPage('/embed/ma/fake', embedPath), false)
  assert.equal(isPage('/embed/ma', demoPath), false)
})
