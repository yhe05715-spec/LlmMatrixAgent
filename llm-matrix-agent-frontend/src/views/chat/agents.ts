import { Code2, Crosshair, GitBranch, MessageCircle, Radio, Zap } from 'lucide-vue-next'

export const agents = {
  jpush: {
    name: '极光推送客服',
    product: '极光推送',
    description: '查找推送接入、目标设置与故障排查文档。',
    docsUrl: 'https://docs.jiguang.cn/jpush',
    icon: Zap,
    suggestions: [
      { label: '指定推送目标', question: '如何只推送给两台设备？', icon: Crosshair },
      { label: '了解标识符', question: 'registration_id 可以用于哪些推送场景？', icon: Code2 },
      { label: '排查消息送达', question: '推送接口返回成功，为什么设备没收到？', icon: MessageCircle },
    ],
  },
  ma: {
    name: 'EngageLab MA 客服',
    product: 'EngageLab MA',
    description: '查找营销自动化的旅程、用户事件和渠道配置文档。',
    docsUrl: 'https://www.engagelab.com/docs/marketing-automation/Product-Overview',
    icon: GitBranch,
    suggestions: [
      { label: '创建旅程', question: '如何创建一个自动化旅程？', icon: GitBranch },
      { label: '设置事件触发', question: '如何用注册事件触发旅程？', icon: Crosshair },
      { label: 'Configure channels', question: 'Which channels need to be configured before sending messages?', icon: Radio },
    ],
  },
} as const

export type AgentAlias = keyof typeof agents
