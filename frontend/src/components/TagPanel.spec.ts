import { flushPromises, mount } from '@vue/test-utils'
import TagPanel from './TagPanel.vue'

test('tag stays visible when deleting it fails', async () => {
  vi.stubGlobal('fetch', vi.fn(async () =>
    new Response(JSON.stringify({ code: 500, data: null, message: 'delete failed' }), { status: 500 })))
  const wrapper = mount(TagPanel, {
    props: {
      iri: 'https://archive.local/id/org/1',
      archiveTags: [{ id: 't1', name: '重点关注', ownerUserId: 1 }],
      availableTags: [],
      currentUser: null
    }
  })
  await wrapper.find('.ant-tag-close-icon').trigger('click')
  await flushPromises()
  expect(wrapper.emitted('error')?.slice(-1)[0]).toEqual(['delete failed'])
  expect(wrapper.emitted('changed')).toBeUndefined()
  expect(wrapper.find('.ant-tag').classes()).not.toContain('ant-tag-hidden')
})

test('compact tag panel hides chips when empty and reveals editors on demand', async () => {
  const wrapper = mount(TagPanel, {
    props: {
      iri: 'https://archive.local/id/person/1',
      archiveTags: [],
      availableTags: [{ id: 't1', name: '重点关注', ownerUserId: 1 }],
      currentUser: null,
      compact: true
    }
  })
  expect(wrapper.text()).not.toContain('当前没有可见标签')
  expect(wrapper.find('.ant-tag').exists()).toBe(false)
  expect(wrapper.text()).toContain('管理标签')
  expect(wrapper.text()).not.toContain('打标')
  await wrapper.get('[data-test="manage-tags"]').trigger('click')
  expect(wrapper.text().replace(/\s/g, '')).toContain('打标')
})
