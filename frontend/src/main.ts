import { createApp } from 'vue'
import Antd from 'ant-design-vue'
import 'ant-design-vue/dist/reset.css'
import 'dayjs/locale/zh-cn'
import '@fontsource-variable/inter'
import '@fontsource/noto-sans-sc/400.css'
import '@fontsource/noto-sans-sc/500.css'
import '@fontsource-variable/jetbrains-mono'
import App from './App.vue'
import router from './router'
import './styles.css'

const app = createApp(App)
app.use(Antd)
app.use(router)
app.mount('#app')
