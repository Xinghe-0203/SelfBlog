<script setup lang="ts">
import { onMounted, ref, watch } from 'vue'
import { adminApi } from '@/api/admin'
import { formatDate } from '@/utils'
import { toast } from '@/utils/toast'
import { useConfirm } from '@/composables/useConfirm'
import { useAdminPage } from './useAdminPage'
import { useSiteStore } from '@/stores/site'
import Icon from '@/components/common/Icon.vue'
import type { Post, TrashPost } from '@/types'

const { confirm, ConfirmDialog } = useConfirm()
const siteStore = useSiteStore()
const viewMode = ref<'posts' | 'trash'>('posts')
const busyPostId = ref<number | null>(null)
const pageSize = 20

// 输入中的搜索词不会改变翻页或操作后重载所用的查询条件。
const keyword = ref('')
const appliedKeyword = ref('')
const statusFilter = ref('')
const {
  records: posts,
  page: currentPage,
  pages: totalPages,
  loading,
  error,
  reload: fetchPosts,
  changePage
} = useAdminPage(
  (pageNum) =>
    adminApi.getPostList({
      pageNum,
      pageSize,
      keyword: appliedKeyword.value || undefined,
      status: statusFilter.value || undefined
    }),
  () => '文章列表暂时无法加载。'
)

const trashKeyword = ref('')
const appliedTrashKeyword = ref('')
const {
  records: trash,
  page: trashPage,
  pages: trashTotalPages,
  loading: trashLoading,
  error: trashError,
  reload: fetchTrash,
  changePage: changeTrashPage
} = useAdminPage(
  (pageNum) =>
    adminApi.getTrashList({
      pageNum,
      pageSize,
      keyword: appliedTrashKeyword.value || undefined
    }),
  () => '回收站暂时无法加载。'
)

function submitSearch() {
  appliedKeyword.value = keyword.value.trim()
  void changePage(1)
}

function submitTrashSearch() {
  appliedTrashKeyword.value = trashKeyword.value.trim()
  void changeTrashPage(1)
}

function openTrash() {
  viewMode.value = 'trash'
  void changeTrashPage(1)
}

function backToPosts() {
  viewMode.value = 'posts'
  void fetchPosts()
}

const statusLabel = (status: number) => {
  if (status === 1) return '公开'
  if (status === 2) return '已隐藏'
  if (status === 3) return '定时发布中'
  return '未发布'
}

// 两个视图共用同一把提交锁。确认期间也不接受第二次操作，取消和失败都要解锁。
async function runPostAction(
  id: number,
  action: {
    confirmation?: { message: string; title: string }
    perform: () => Promise<unknown>
    success: string
    failure: string
  }
) {
  if (busyPostId.value !== null) return
  busyPostId.value = id
  try {
    const { confirmation } = action
    if (confirmation && !(await confirm(confirmation.message, confirmation.title))) return
    await action.perform()
    toast.success(action.success)
    // 提交期间可以切换视图。按完成时所在的列表刷新，避免把旧数据留在屏幕上。
    if (viewMode.value === 'posts') await fetchPosts()
    else await fetchTrash()
  } catch {
    toast.error(action.failure)
  } finally {
    busyPostId.value = null
  }
}

function togglePin(post: Post) {
  const pinned = !post.pinnedAt
  return runPostAction(post.id, {
    perform: () => adminApi.pinPost(post.id, pinned),
    success: pinned ? '已置顶，前台「最新」列表里会排在最前' : '已取消置顶',
    failure: '操作失败，请稍后重试'
  })
}

function deletePost(post: Post) {
  return runPostAction(post.id, {
    confirmation: {
      title: '删除文章',
      message: `确定删除《${post.title}》吗？文章会进入回收站，之后可以恢复。`
    },
    perform: () => adminApi.deletePost(post.id),
    success: '文章已移入回收站',
    failure: '删除失败，请稍后重试'
  })
}

function restoreTrash(item: TrashPost) {
  return runPostAction(item.id, {
    confirmation: {
      title: '恢复文章',
      message: `确定把《${item.title}》恢复到文章列表吗？互动数据与标签会一并恢复。`
    },
    perform: () => adminApi.restoreFromTrash(item.id),
    success: '文章已恢复',
    failure: '恢复失败，请稍后重试'
  })
}

function purgeTrash(item: TrashPost) {
  return runPostAction(item.id, {
    confirmation: {
      title: '彻底删除',
      message: `确定彻底删除《${item.title}》吗？文章与它的评论、点赞、修订历史都会被永久删除，无法恢复。`
    },
    perform: () => adminApi.purgeFromTrash(item.id),
    success: '文章已彻底删除',
    failure: '彻底删除失败，请稍后重试'
  })
}

watch(statusFilter, () => void changePage(1))

onMounted(fetchPosts)
</script>

<template>
  <div class="admin-posts">
    <header class="page-heading">
      <div>
        <h1>{{ viewMode === 'posts' ? '文章管理' : '回收站' }}</h1>
        <p v-if="viewMode === 'posts'">管理博客文章，编辑内容或检查前台展示。</p>
        <p v-else>已删除的文章暂存在这里，可以恢复，也可以彻底删除。</p>
      </div>
      <div class="heading-actions">
        <button
          type="button"
          class="ghost-btn"
          :class="{ 'ghost-btn--active': viewMode === 'trash' }"
          @click="viewMode === 'posts' ? openTrash() : backToPosts()"
        >
          <Icon :name="viewMode === 'posts' ? 'archive' : 'chevron-left'" :size="16" />
          {{ viewMode === 'posts' ? '回收站' : '返回文章列表' }}
        </button>
        <router-link
          v-if="viewMode === 'posts'"
          :to="`${siteStore.adminRoot}/write`"
          class="new-post"
          ><Icon name="plus" :size="16" />写文章</router-link
        >
      </div>
    </header>

    <!-- ==================== 文章列表 ==================== -->
    <template v-if="viewMode === 'posts'">
      <form class="toolbar" @submit.prevent="submitSearch">
        <label class="search-box">
          <Icon name="search" :size="16" />
          <input
            v-model="keyword"
            type="search"
            aria-label="搜索文章标题或关键词"
            placeholder="搜索文章标题或关键词"
          />
        </label>
        <select v-model="statusFilter" aria-label="筛选文章状态">
          <option value="">所有状态</option>
          <option value="1">公开</option>
          <option value="0">未发布</option>
          <option value="3">定时发布中</option>
          <option value="2">已隐藏</option>
        </select>
        <button type="submit" class="search-button">搜索</button>
      </form>

      <div v-if="loading" class="state-panel" role="status">正在加载文章…</div>
      <div v-else-if="error" class="state-panel state-panel--error" role="alert">
        <p>{{ error }}</p>
        <button type="button" @click="fetchPosts">重新加载</button>
      </div>
      <div v-else-if="posts.length === 0" class="state-panel">
        没有找到文章。<router-link :to="`${siteStore.adminRoot}/write`">写一篇新文章</router-link>
      </div>

      <div v-else class="post-table-wrap">
        <table class="post-table">
          <thead>
            <tr>
              <th>文章</th>
              <th>状态</th>
              <th>发布时间</th>
              <th>阅读</th>
              <th>操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="post in posts" :key="post.id">
              <td class="title-cell">
                <span v-if="post.pinnedAt" class="pin-badge">
                  <Icon name="arrow-up" :size="12" />置顶
                </span>
                <router-link :to="`${siteStore.adminRoot}/edit/${post.id}`">{{
                  post.title
                }}</router-link>
                <span v-if="post.category" class="category">{{ post.category }}</span>
              </td>
              <td>
                <span
                  class="status"
                  :class="{
                    'status-public': post.status === 1,
                    'status-scheduled': post.status === 3
                  }"
                  >{{ statusLabel(post.status) }}</span
                >
              </td>
              <td class="muted">
                <template v-if="post.status === 3 && post.scheduledAt">
                  <span class="scheduled-time">
                    <Icon name="clock" :size="12" />
                    {{ formatDate(post.scheduledAt, 'MM-DD HH:mm') }}
                  </span>
                </template>
                <template v-else>{{ formatDate(post.createTime, 'YYYY-MM-DD') }}</template>
              </td>
              <td class="muted">{{ post.viewCount || 0 }}</td>
              <td>
                <div class="row-actions">
                  <router-link :to="`/post/${post.id}`">查看</router-link>
                  <router-link :to="`${siteStore.adminRoot}/edit/${post.id}`">编辑</router-link>
                  <router-link :to="`${siteStore.adminRoot}/seo?postId=${post.id}`"
                    >SEO</router-link
                  >
                  <button
                    type="button"
                    class="pin-action"
                    :disabled="busyPostId !== null"
                    @click="togglePin(post)"
                  >
                    {{ post.pinnedAt ? '取消置顶' : '置顶' }}
                  </button>
                  <button type="button" :disabled="busyPostId !== null" @click="deletePost(post)">
                    删除
                  </button>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>

      <nav v-if="!loading && !error && totalPages > 1" class="pagination" aria-label="文章管理分页">
        <button type="button" :disabled="currentPage <= 1" @click="changePage(currentPage - 1)">
          <Icon name="chevron-left" :size="16" />上一页
        </button>
        <span>{{ currentPage }} / {{ totalPages }}</span>
        <button
          type="button"
          :disabled="currentPage >= totalPages"
          @click="changePage(currentPage + 1)"
        >
          下一页<Icon name="chevron-right" :size="16" />
        </button>
      </nav>
    </template>

    <!-- ==================== 回收站 ==================== -->
    <template v-else>
      <form class="toolbar" @submit.prevent="submitTrashSearch">
        <label class="search-box">
          <Icon name="search" :size="16" />
          <input
            v-model="trashKeyword"
            type="search"
            aria-label="在回收站里搜索文章标题"
            placeholder="在回收站里搜索标题"
          />
        </label>
        <button type="submit" class="search-button">搜索</button>
      </form>

      <div v-if="trashLoading" class="state-panel" role="status">正在加载回收站…</div>
      <div v-else-if="trashError" class="state-panel state-panel--error" role="alert">
        <p>{{ trashError }}</p>
        <button type="button" @click="fetchTrash">重新加载</button>
      </div>
      <div v-else-if="trash.length === 0" class="state-panel">
        回收站是空的。删除的文章会先来到这里，可以随时恢复或彻底删除。
      </div>

      <div v-else class="post-table-wrap">
        <table class="post-table">
          <thead>
            <tr>
              <th>文章</th>
              <th>删除前的状态</th>
              <th>删除时间</th>
              <th>删除前阅读</th>
              <th>操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="item in trash" :key="item.id">
              <td class="title-cell">
                <span class="trash-title">{{ item.title }}</span>
                <span v-if="item.category" class="category">{{ item.category }}</span>
              </td>
              <td>
                <span class="status">{{ statusLabel(item.status ?? 1) }}</span>
              </td>
              <td class="muted">{{ formatDate(item.deletedAt, 'YYYY-MM-DD HH:mm') }}</td>
              <td class="muted">{{ item.viewCount || 0 }}</td>
              <td>
                <div class="row-actions">
                  <button
                    type="button"
                    class="restore-action"
                    :disabled="busyPostId !== null"
                    @click="restoreTrash(item)"
                  >
                    恢复
                  </button>
                  <button type="button" :disabled="busyPostId !== null" @click="purgeTrash(item)">
                    彻底删除
                  </button>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>

      <nav
        v-if="!trashLoading && !trashError && trashTotalPages > 1"
        class="pagination"
        aria-label="回收站分页"
      >
        <button type="button" :disabled="trashPage <= 1" @click="changeTrashPage(trashPage - 1)">
          <Icon name="chevron-left" :size="16" />上一页
        </button>
        <span>{{ trashPage }} / {{ trashTotalPages }}</span>
        <button
          type="button"
          :disabled="trashPage >= trashTotalPages"
          @click="changeTrashPage(trashPage + 1)"
        >
          下一页<Icon name="chevron-right" :size="16" />
        </button>
      </nav>
    </template>

    <ConfirmDialog />
  </div>
</template>

<style scoped>
.admin-posts {
  margin: 0 auto;
}
.page-heading {
  display: flex;
  align-items: end;
  justify-content: space-between;
  gap: 15px;
  margin-bottom: 22px;
}
.page-heading h1 {
  margin: 0;
  font-size: var(--text-2xl);
}
.page-heading p:last-child {
  margin: 8px 0 0;
  color: var(--text-muted);
  font-size: var(--text-sm);
}
.heading-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 9px;
}
.ghost-btn {
  display: inline-flex;
  align-items: center;
  flex: 0 0 auto;
  gap: 6px;
  min-height: 44px;
  padding-inline: 12px;
  border: 1px solid var(--border-light);
  border-radius: var(--radius);
  background: var(--surface-primary);
  color: var(--text-secondary);
  font: inherit;
  font-size: var(--text-sm);
  cursor: pointer;
}
.ghost-btn:hover,
.ghost-btn--active {
  border-color: var(--accent);
  color: var(--accent);
}
.new-post {
  display: inline-flex;
  align-items: center;
  flex: 0 0 auto;
  gap: 6px;
  min-height: 44px;
  padding-inline: 14px;
  border-radius: var(--radius);
  background: var(--accent);
  color: var(--text-inverse);
  font-size: var(--text-sm);
  font-weight: 600;
}
.new-post:hover {
  background: var(--accent-dark);
}
.toolbar {
  display: flex;
  gap: 9px;
  margin-bottom: 16px;
}
.search-box {
  display: flex;
  align-items: center;
  gap: 9px;
  flex: 1;
  min-width: 0;
  padding: 0 11px;
  border: 1px solid var(--border-light);
  border-radius: var(--radius);
  background: var(--surface-primary);
  color: var(--text-muted);
}
.search-box:focus-within {
  border-color: var(--accent);
  outline: 2px solid var(--accent-light);
  outline-offset: 1px;
}
.search-box input {
  width: 100%;
  min-width: 0;
  height: 42px;
  border: 0;
  outline: 0;
  background: transparent;
  color: var(--text-primary);
  font: inherit;
  font-size: var(--text-sm);
}
.toolbar select,
.search-button {
  min-height: 44px;
  padding: 0 12px;
  border: 1px solid var(--border-light);
  border-radius: var(--radius);
  background: var(--surface-primary);
  color: var(--text-primary);
  font: inherit;
  font-size: var(--text-sm);
}
.search-button {
  border-color: var(--accent);
  background: var(--accent);
  color: var(--text-inverse);
  cursor: pointer;
}
.search-button:hover {
  background: var(--accent-dark);
}
.state-panel {
  display: grid;
  justify-items: start;
  gap: 14px;
  padding: 30px 22px;
  border: 1px solid var(--border-light);
  border-radius: var(--radius-lg);
  background: var(--surface-primary);
  color: var(--text-secondary);
  font-size: var(--text-sm);
}
.state-panel--error {
  color: var(--text-secondary);
}
.state-panel button {
  min-height: 44px;
  padding-inline: 14px;
  border: 1px solid var(--border-light);
  border-radius: var(--radius);
  background: transparent;
  color: var(--text-primary);
  cursor: pointer;
}
.post-table-wrap {
  overflow-x: auto;
  overscroll-behavior-x: contain;
  border: 1px solid var(--border-light);
  border-radius: var(--radius-lg);
  background: var(--surface-primary);
}
.post-table {
  width: 100%;
  border-collapse: collapse;
  text-align: left;
}
.post-table th,
.post-table td {
  padding: 13px 15px;
  border-bottom: 1px solid var(--border-light);
  white-space: nowrap;
}
.post-table th {
  /* 表头压在 --bg-secondary 上：弱化档只有 4.46，用次级档过 AA。 */
  color: var(--text-secondary);
  background: var(--bg-secondary);
  font-size: var(--text-xs);
  font-weight: 600;
}
.post-table tbody tr:last-child td {
  border-bottom: 0;
}
.title-cell {
  min-width: 240px;
  white-space: normal !important;
  overflow-wrap: anywhere;
}
.title-cell > a {
  color: var(--text-primary);
  font-size: var(--text-sm);
  font-weight: 600;
}
.title-cell > a:hover {
  color: var(--accent);
}
.category {
  display: block;
  margin-top: 4px;
  color: var(--text-muted);
  font-size: var(--text-2xs);
}
.status {
  display: inline-block;
  padding: 3px 8px;
  border-radius: var(--radius-xs);
  background: var(--bg-secondary);
  color: var(--text-secondary);
  font-size: var(--text-2xs);
}
.status-public {
  background: var(--accent-light);
  color: var(--accent);
}
/* 「定时发布中」用警示档：这是唯一一种「保存了但还没上线」的状态。
   文字色必须用 --warning-ink：色板色 --warning 直接压淡底过不了 AA（见 variables.css 注释）。 */
.status-scheduled {
  background: var(--warning-light);
  color: var(--warning-ink);
}
.scheduled-time {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  color: var(--warning-ink);
}
/* 置顶徽标：与「公开」状态同一档强调色，标题前的小标签 */
.pin-badge {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  margin-right: 6px;
  padding: 2px 7px;
  border-radius: var(--radius-xs);
  background: var(--accent-light);
  color: var(--accent);
  font-size: var(--text-2xs);
  font-weight: 600;
}
.trash-title {
  color: var(--text-secondary);
  font-size: var(--text-sm);
  font-weight: 600;
}
.muted {
  color: var(--text-muted);
  font-size: var(--text-xs);
}
.row-actions {
  display: flex;
  gap: 4px;
}
.row-actions a,
.row-actions button {
  display: inline-flex;
  align-items: center;
  min-height: 36px;
  padding-inline: 9px;
  border-radius: var(--radius-sm);
  color: var(--text-secondary);
  font: inherit;
  font-size: var(--text-xs);
}
.row-actions a:hover,
.row-actions button:hover {
  background: var(--bg-secondary);
  color: var(--accent);
}
.row-actions button:hover {
  color: var(--error);
}
/* 置顶/恢复是正向操作，悬停色用强调色而不是删除红 */
.row-actions .pin-action:hover,
.row-actions .restore-action:hover {
  color: var(--accent);
}
.row-actions .pin-action:disabled,
.row-actions .restore-action:disabled {
  color: var(--text-muted);
  cursor: default;
}
.pagination {
  display: flex;
  justify-content: center;
  align-items: center;
  gap: 17px;
  padding: 18px 0 0;
  color: var(--text-muted);
  font-size: var(--text-xs);
}
.pagination button {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  min-height: 44px;
  padding-inline: 10px;
  border-radius: var(--radius);
  color: var(--accent);
  font: inherit;
  font-size: var(--text-xs);
}
.pagination button:hover:not(:disabled) {
  background: var(--accent-light);
}
.pagination button:disabled {
  color: var(--text-muted);
  cursor: default;
  opacity: 0.5;
}
@media (max-width: 660px) {
  .page-heading {
    align-items: start;
    flex-wrap: wrap;
  }
  .new-post span {
    display: none;
  }
  .toolbar {
    flex-wrap: wrap;
  }
  .search-box {
    flex-basis: 100%;
  }
  .toolbar select {
    flex: 1;
  }
}
</style>
