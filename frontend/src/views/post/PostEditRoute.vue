<script setup lang="ts">
import { computed, ref } from 'vue'
import {
  onBeforeRouteLeave,
  onBeforeRouteUpdate,
  useRoute,
  type RouteLocationNormalized
} from 'vue-router'
import PostEdit from './PostEdit.vue'

const route = useRoute()
const editor = ref<InstanceType<typeof PostEdit> | null>(null)

function identity(location: RouteLocationNormalized) {
  return JSON.stringify([location.params.id, location.query.draft])
}
const documentKey = computed(() => identity(route))

function canLeave() {
  return !editor.value?.dirty || window.confirm('有未保存的更改，确定要离开吗？')
}

onBeforeRouteLeave(canLeave)
onBeforeRouteUpdate((to, from) => identity(to) === identity(from) || canLeave())
</script>

<template>
  <!-- 同一路由换稿也要重建编辑器，隔离表单、撤销栈、自动保存和迟到响应。 -->
  <PostEdit ref="editor" :key="documentKey" />
</template>
