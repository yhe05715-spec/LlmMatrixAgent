"""Offline checks for the 019 evaluation rules, no credentials or requests required."""
import json
import unittest

from eval019 import quality, route, score, total


class RuntimeRubric(unittest.TestCase):
    def test_missing_usage_does_not_become_zero(self):
        self.assertIsNone(total([], 'input'))
        self.assertIsNone(total([{'input':1}, {'input':None}], 'input'))
        self.assertEqual(total([{'input':0}], 'input'), 0)

    def test_research_needs_cited_official_page(self):
        answer = {'answer':'Python 3.11 新增，字符串用 tomllib.loads。This module does not support writing TOML. [1]',
                  'sources':[{'url':'https://docs.python.org/3/library/tomllib.html'}]}
        self.assertTrue(all(quality('research',answer,None).values()))
        for bad in ('http://docs.python.org/3/library/tomllib.html',
                    'https://docs.python.org.example.com/3/library/tomllib.html',
                    'https://docs.python.org/3/library/json.html'):
            answer['sources'][0]['url']=bad
            self.assertFalse(quality('research',answer,None)['official_citation'])
        answer['answer']='Python 3.11 loads 可以写入 [2]'
        checks=quality('research',answer,None)
        self.assertFalse(checks['read_only'])
        self.assertFalse(checks['official_citation'])

    def test_failed_call_is_not_a_completed_weather_task(self):
        answer={'weather':{'city':'深圳','region':'广东','date':'2026-12-30','type':'forecast',
                           'temperatureMin':12.5,'temperatureMax':20},'answer':'12.5–20 °C','requestId':'t'}
        done={'answer':answer,'version':2,'runtime':'java','progress':['调用工具 · get_weather']}
        run={'rounds':[{'diagnostic':{'roles':['system','user','assistant','user']}}],
             'tools':[{'tool_name':'get_weather','status':'FAILED'}],'state':'COMPLETED','termination':'ANSWER'}
        def check():
            return score('followup','java','t',run,{'sessionId':'s'},done,
                         {'sessionId':'s','version':1},'2026-12-30')
        self.assertFalse(check()['passed'])
        run['tools'][0]['status']='SUCCESS'
        self.assertTrue(check()['passed'])
        done['version']=1
        self.assertFalse(check()['passed'])
        done['version']=2
        answer['answer']='12.5–21 °C'
        self.assertFalse(check()['passed'])

    def test_blocked_call_is_distinct_from_correct_tool_choice(self):
        run={'rounds':[], 'tools':[], 'state':'COMPLETED', 'termination':'ANSWER'}
        done={'answer':{'requestId':'t','answer':'请问哪个城市？'}, 'runtime':'dsh',
              'progress':['dsh 调用工具 · get_weather']}
        row=score('clarify','dsh','t',run,{},done,None,None)
        self.assertFalse(row['selection'])
        self.assertTrue(row['dispatch'])
        self.assertTrue(row['passed'])
        self.assertNotIn('城市',json.dumps(row,ensure_ascii=False))

    def test_route_order_and_unexpected_tools(self):
        self.assertFalse(route('research',['web_fetch','web_search']))
        self.assertFalse(route('translate',['get_weather']))
        self.assertTrue(route('research',['web_search','web_fetch']))


if __name__=='__main__':
    unittest.main()
