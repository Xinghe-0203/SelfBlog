import { describe, it, expect, beforeEach, afterEach, vi } from 'vitest'
import { setActivePinia, createPinia } from 'pinia'
import { useThemeStore } from '../theme'

describe('Theme Store', () => {
  beforeEach(() => {
    localStorage.removeItem('edu_theme')
    setActivePinia(createPinia())
  })
  afterEach(() => {
    useThemeStore().destroyTheme()
    document.documentElement.classList.remove('dark-mode', 'theme-changing')
    localStorage.removeItem('edu_theme')
    vi.unstubAllGlobals()
  })

  it('changes foreground and background atomically, then restores ordinary motion', () => {
    const frames: FrameRequestCallback[] = []
    vi.stubGlobal('requestAnimationFrame', (callback: FrameRequestCallback) => {
      frames.push(callback)
      return frames.length
    })
    const store = useThemeStore()
    store.setTheme('dark')
    expect(document.documentElement.classList.contains('theme-changing')).toBe(true)
    expect(document.documentElement.classList.contains('dark-mode')).toBe(true)
    frames.shift()?.(0)
    frames.shift()?.(0)
    expect(document.documentElement.classList.contains('theme-changing')).toBe(false)
  })

  it('should initialize with default theme', () => {
    const store = useThemeStore()
    expect(store.theme).toBeDefined()
    expect(['light', 'dark', 'system']).toContain(store.theme)
  })

  it('tracks live OS changes only in system mode', () => {
    const media = Object.assign(new EventTarget(), { matches: false })
    vi.stubGlobal('matchMedia', () => media)
    const store = useThemeStore()
    store.initTheme()
    store.toggleTheme()
    store.toggleTheme()
    expect(store.currentTheme).toBe('light')
    media.matches = true
    media.dispatchEvent(new Event('change'))
    expect(document.documentElement.classList.contains('dark-mode')).toBe(true)
    expect(store.currentTheme).toBe('dark')
    expect(store.isDarkMode).toBe(true)
    expect(localStorage.getItem('edu_theme')).toBe('system')
    store.toggleTheme()
    expect(store.isDarkMode).toBe(false)
    media.dispatchEvent(new Event('change'))
    expect(store.isDarkMode).toBe(false)
  })

  it('should toggle theme', () => {
    const store = useThemeStore()
    store.initTheme()
    const initial = store.theme
    store.toggleTheme()
    expect(store.theme).not.toBe(initial)
  })
})
