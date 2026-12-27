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
