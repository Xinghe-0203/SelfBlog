<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { postApi } from '@/api/post'
import { formatDate } from '@/utils'
import type { PostArchiveItem } from '@/types'
import PageFrame from '@/components/pages/PageFrame.vue'
import { usePageConfig } from '@/composables/usePageConfig'
import { usePageSeo } from '@/composables/usePageSeo'
import { useLatestRequest } from '@/composables/useLatestRequest'
const { config, text, module: showModule } = usePageConfig('archives')
usePageSeo('archives', () => ({
  title: text('title', '文章归档'),
  description: text('description', '按时间回看这里发布过的文章。'),
  url: '/archives'
}))

interface ArchiveGroup {
  key: string
  label: string
  posts: PostArchiveItem[]
}

const posts = ref<PostArchiveItem[]>([])
const loading = ref(true)
const error = ref('')
/** 挂载与「重新加载」都会发请求：被取代的那一次不得再追加或覆盖列表。 */
const beginArchiveRequest = useLatestRequest().begin

// 与归档分组使用同一个发布日历日，避免 UTC 午夜在西半球变成上月末。
function calendarLabel(date: string, pattern: string) {
  return date ? formatDate(`${date.slice(0, 10)}T00:00:00`, pattern) : ''
}

const archiveGroups = computed<ArchiveGroup[]>(() => {
  const groups = new Map<string, PostArchiveItem[]>()
  for (const post of posts.value) {
    const date = post.createTime || ''
    const key = date.slice(0, 7) || 'undated'
    const monthPosts = groups.get(key) || []
    monthPosts.push(post)
    groups.set(key, monthPosts)
  }

  return [...groups.entries()]
    .sort(([left], [right]) => right.localeCompare(left))
    .map(([key, groupedPosts]) => ({
      key,
      label: key === 'undated' ? '日期未记录' : calendarLabel(`${key}-01`, 'YYYY年 MM月'),
      posts: groupedPosts
    }))
})

const fetchArchives = async () => {
  const isLatest = beginArchiveRequest()
  loading.value = true
  error.value = ''
  try {
    const response = await postApi.getArchives()
    if (!isLatest()) return
    posts.value = response.data || []
  } catch {
    if (!isLatest()) return
    error.value = '归档暂时无法加载，请稍后重试。'
  } finally {
    if (isLatest()) loading.value = false
  }
}

onMounted(fetchArchives)
</script>

<template>
  <PageFrame :config="config" class="archives-page">
    <header class="page-heading">
      <h1>{{ text('title', '文章归档') }}</h1>
      <p v-if="text('description', '按时间回看这里发布过的文章。')">
        {{ text('description', '按时间回看这里发布过的文章。') }}
      </p>
    </header>

    <div v-if="loading" class="state-panel" role="status">正在整理文章归档…</div>
    <div v-else-if="error" class="state-panel state-panel--error" role="alert">
      <p>{{ error }}</p>
      <button type="button" @click="fetchArchives">重新加载</button>
    </div>
    <div v-else-if="archiveGroups.length === 0" class="state-panel">还没有发布文章。</div>

    <div v-else class="archive-list">
      <section
        v-for="group in archiveGroups"
        :key="group.key"
        class="archive-group"
        v-scroll-reveal="{ stagger: true }"
      >
        <h2>
          {{ group.label }}<span v-if="showModule('count')">{{ group.posts.length }}</span>
        </h2>
        <ol>
          <li v-for="post in group.posts" :key="post.id">
            <time :datetime="post.createTime">
              {{ calendarLabel(post.createTime, 'MM月DD日') }}
            </time>
            <router-link :to="`/post/${post.id}`">{{ post.title }}</router-link>
            <span v-if="showModule('category') && post.category" class="category">{{
              post.category
            }}</span>
          </li>
        </ol>
      </section>
    </div>
  </PageFrame>
</template>

<style scoped>
.archives-page {
  max-width: var(--page-width, 920px);
  margin: 0 auto;
  padding: var(--page-padding-block, 24px) 24px 48px;
  color: var(--text-primary);
}
.page-heading {
  padding-bottom: 26px;
}
.page-heading h1 {
  margin: 0;
  font-family: var(--font-display);
  font-size: var(--text-4xl);
  font-weight: 700;
  letter-spacing: -0.03em;
}
.page-heading > p:last-child {
  margin: 14px 0 0;
  max-width: 56ch;
  color: var(--text-secondary);
  font-size: var(--text-sm);
  line-height: 1.8;
}
.archive-list {
  padding: 6px 28px;
  border: 1px solid var(--border-light);
  border-radius: var(--radius-xl);
  /* 浮起档：纯色画布别名回 --surface-primary，壁纸画布上是纸面之上的一档。 */
  background: var(--surface-raised);
  box-shadow: var(--shadow-xs);
}
.archive-group {
  display: grid;
  grid-template-columns: 165px minmax(0, 1fr);
  gap: var(--page-section-gap, 24px);
  padding: 30px 0;
  border-bottom: 1px solid var(--border-solid);
}
.archive-group:last-child {
  border-bottom: 0;
}
.archive-group h2 {
  display: flex;
  align-items: baseline;
  gap: 10px;
  margin: 4px 0 0;
  font-family: var(--font-display);
  font-size: var(--text-lg);
  font-weight: 650;
  letter-spacing: -0.01em;
}
.archive-group h2 span {
  color: var(--text-muted);
  font: 500 var(--text-2xs) var(--font-sans);
}
.archive-group ol {
  display: flex;
  flex-direction: column;
  gap: 14px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.archive-group li {
  display: grid;
  grid-template-columns: 68px minmax(0, 1fr) auto;
  align-items: baseline;
  gap: 12px;
}
.archive-group time {
  color: var(--text-muted);
  font-size: var(--text-xs);
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}
.archive-group a {
  color: var(--text-primary);
  font-size: var(--text-sm);
  line-height: 1.6;
  text-decoration: none;
  transition: color var(--transition-fast);
}
.archive-group a:hover {
  color: var(--primary);
}
.category {
  color: var(--text-muted);
  font-size: var(--text-xs);
}
.state-panel {
  margin-top: 28px;
  padding: 35px 20px;
  border: 1px dashed var(--border-solid);
  border-radius: var(--radius-lg);
  color: var(--text-muted);
  text-align: center;
}
.state-panel--error {
  color: var(--text-secondary);
}
.state-panel button {
  padding: 8px 12px;
  border: 1px solid var(--border-solid);
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--text-primary);
  cursor: pointer;
}
.state-panel button:hover {
  border-color: var(--primary);
  color: var(--primary);
}
@media (max-width: 620px) {
  .archives-page {
    padding: 8px 18px 36px;
  }
  .archive-group {
    grid-template-columns: 1fr;
    gap: 16px;
  }
  .archive-list {
    padding-inline: 20px;
  }
  .archive-group h2 {
    margin: 0;
  }
  .archive-group li {
    grid-template-columns: 55px minmax(0, 1fr);
    gap: 8px;
  }
  .category {
    display: none;
  }
}
</style>
