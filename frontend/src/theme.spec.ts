import { archiveTheme, FONT_STACK } from './theme'

test('archive theme uses Orca dark tokens and Inter stack', () => {
  expect(archiveTheme.token.colorPrimary).toBe('#f7f8f8')
  expect(archiveTheme.token.colorTextLightSolid).toBe('#08090a')
  expect(archiveTheme.token.colorBgBase).toBe('#08090a')
  expect(archiveTheme.token.fontFamily).toBe(FONT_STACK)
  expect(FONT_STACK.startsWith('"Inter"')).toBe(true)
})
