<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { postApi } from '@/api/post'
import { tagApi } from '@/api/tag'
import ArticleList from '@/components/post/ArticleList.vue'
import Icon from '@/components/common/Icon.vue'
import type { Tag } from '@/types'
import PageFrame from '@/components/pages/PageFrame.vue'
import { usePageConfig } from '@/composables/usePageConfig'
import { usePageSeo } from '@/composables/usePageSeo'
import { useArticlePages } from '@/composables/useArticlePages'
const { config, text, module: showModule, preview } = usePageConfig('tag')

const route = useRoute()
const tag = ref<Tag | null>(null)
const tagId = computed(() => preview?.tagId?.value || String(route.params.id))
const { posts, loading, error, currentPage, total: totalPosts, hasMore, load } = useArticlePages()

usePageSeo('tag', () => ({
  title: tag.value?.name || '标签详情',
  description: text('description', ''),
  url: `/tag/${tag.value?.id || route.params.id}`,
  // 与服务端渲染同一判定：标签存在**且**有已发布文章才收录。
  // 空标签页仍然可访问（作者可能刚建好就分享链接），但只有标题的清单页是薄内容。
  // totalPosts 来自列表接口的 total，翻到第 2 页时也仍然正确。
  indexable: !!tag.value && totalPosts.value > 0
}))
const pageSize = 12

function fetchTag() {
  // 先清空旧标题和收录状态；标签信息与文章只有在同一轮请求成功后才一起展示。
  tag.value = null
  const id = tagId.value
  return load(
    1,
    async (pageNum) => {
      const [details, page] = await Promise.all([
        tagApi.getTagById(id),
        postApi.advancedSearch({ tagId: id, pageNum, pageSize })
      ])
      if (!details.data) throw new Error('标签不存在')
      return { ...page, tag: details.data }
    },
    {
      failure: '标签不存在，或文章列表暂时无法加载。',
      onLoaded: (response) => {
        tag.value = response.tag
      }
    }
  )
}

function loadMore() {
  return load(
    currentPage.value + 1,
    (pageNum) => postApi.advancedSearch({ tagId: tagId.value, pageNum, pageSize }),
    { append: true, failure: '更多文章暂时无法加载，请重试。' }
  )
}

watch(tagId, fetchTag, { immediate: true })
</script>

<template>
  <PageFrame :config="config" class="tag-page">
    <router-link to="/" class="back-link"
      ><Icon name="chevron-left" :size="16" />返回首页</router-link
    >

    <div v-if="loading && !tag" class="state-panel" role="status">正在加载标签…</div>
    <div v-else-if="error && !tag" class="state-panel state-panel--error" role="alert">
      <p>{{ error }}</p>
      <button class="btn btn-secondary" type="button" @click="fetchTag">重新加载</button>
    </div>

    <template v-else-if="tag">
      <header class="tag-heading">
        <h1><span>#</span>{{ tag.name }}</h1>
        <p v-if="text('description', '')">{{ text('description', '') }}</p>
        <p v-if="showModule('count')">{{ totalPosts }} 篇相关文章</p>
      </header>

      <div v-if="posts.length === 0" class="state-panel">这个标签下还没有文章。</div>
      <ArticleList v-else :posts="posts" heading="h2" />

      <div v-if="error && posts.length" class="load-error" role="alert">{{ error }}</div>
      <div v-if="hasMore" class="load-more">
        <button type="button" :disabled="loading" @click="loadMore">
          {{ loading ? '加载中…' : '加载更多文章' }}
        </button>
      </div>
      <p v-else-if="posts.length" class="end-note">已显示该标签下的全部文章</p>
    </template>
  </PageFrame>
</template>

<style scoped>
.tag-page {
  max-width: var(--page-width, 920px);
  margin: 0 auto;
  padding: var(--page-padding-block, 24px) 24px 48px;
  color: var(--text-primary);
}
.back-link {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  min-height: 44px;
  margin-bottom: 12px;
  color: var(--text-muted);
  font-size: var(--text-xs);
  text-decoration: none;
}
.back-link:hover {
  color: var(--primary);
}
.tag-heading {
  padding: 8px 0 28px;
}
.tag-heading h1 {
  margin: 0;
  font-family: var(--font-display);
  font-size: var(--text-4xl);
  font-weight: 700;
  letter-spacing: -0.03em;
  overflow-wrap: anywhere;
}
.tag-heading h1 span {
  margin-right: 5px;
  color: var(--primary);
}
.tag-heading > p:last-child {
  margin: 12px 0 0;
  color: var(--text-muted);
  font-size: var(--text-sm);
}
.state-panel {
  margin-top: 25px;
  padding: 35px 20px;
  border: 1px dashed var(--border-solid);
  border-radius: var(--radius-lg);
  color: var(--text-muted);
  text-align: center;
}
.state-panel--error {
  color: var(--text-secondary);
}
.load-more {
  display: flex;
  justify-content: center;
  padding-top: 22px;
}
.load-more button {
  min-height: 44px;
  padding: 9px 20px;
  border: 1px solid var(--border-solid);
  border-radius: var(--radius-full);
  background: var(--surface-primary);
  color: var(--text-primary);
  cursor: pointer;
  font: inherit;
  font-size: var(--text-sm);
  transition:
    border-color var(--transition-fast),
    color var(--transition-fast);
}
.load-more button:hover:not(:disabled) {
  border-color: var(--primary);
  color: var(--primary);
}
.load-more button:disabled {
  cursor: default;
  opacity: 0.6;
}
.load-error,
.end-note {
  margin: 18px 0 0;
  color: var(--text-muted);
  font-size: var(--text-xs);
  text-align: center;
}
@media (max-width: 600px) {
  .tag-page {
    padding: 8px 18px 36px;
  }
}
</style>
