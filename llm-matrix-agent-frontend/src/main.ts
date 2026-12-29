import { createApp } from 'vue'
import App from './App.vue'
import './style.css'

import { initializeHistory } from './views/chat/history'
import { demoPath, isPage } from './routes'

async function mount() {
  if (!isPage(location.pathname, demoPath)) await initializeHistory()
  createApp(App).mount('#app')
}
void mount()
