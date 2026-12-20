import { createTheme, type MantineColorsTuple } from '@mantine/core';

// TestFlow blue – shade 6 is the brand colour #0078D4. The other colours are CSS variables in styles.css.
const tfBlue: MantineColorsTuple = [
  '#E6F2FB', '#CCE4F7', '#99C9EF', '#66AEE7', '#3393DF',
  '#1A86DA', '#0078D4', '#006BBE', '#005A9E', '#004578',
];

// For notifications: the same green and red as --sc-pass-dot and --sc-fail-dot in styles.css.
const one = (c: string): MantineColorsTuple => [c, c, c, c, c, c, c, c, c, c];

/** Every Mantine field looks like a soft inset well. */
const field = { classNames: { input: 'sc-field' }, defaultProps: { radius: 'md', size: 'md' } };

export const theme = createTheme({
  primaryColor: 'tfblue',
  primaryShade: 6,
  respectReducedMotion: true, // menus and dialogs open at once when the computer asks for less motion
  colors: { tfblue: tfBlue, scpass: one('#1F9D55'), scfail: one('#D13438') },
  white: '#FFFFFF',
  black: '#0B1B32',
  fontFamily: 'Inter, "Segoe UI", system-ui, sans-serif',
  fontFamilyMonospace: '"JetBrains Mono", Consolas, monospace',
  headings: {
    fontFamily: 'Poppins, "Segoe UI", sans-serif',
    fontWeight: '700',
    sizes: { h1: { fontSize: '30px', lineHeight: '1.2' }, h2: { fontSize: '24px', lineHeight: '1.25' }, h3: { fontSize: '19px', lineHeight: '1.3' } },
  },
  defaultRadius: 'md',
  radius: { xs: '6px', sm: '10px', md: '14px', lg: '16px', xl: '24px' },
  fontSizes: { xs: '13px', sm: '14px', md: '16px', lg: '18px', xl: '22px' },
  spacing: { xs: '8px', sm: '12px', md: '18px', lg: '24px', xl: '32px' },
  components: {
    Button: { defaultProps: { radius: 'xl', size: 'md' } },
    TextInput: field,
    PasswordInput: field,
    Modal: {
      defaultProps: { radius: 'xl', centered: true, size: 480, closeButtonProps: { 'aria-label': 'Close' } },
      styles: {
        content: { background: 'var(--sc-bg)' }, header: { background: 'var(--sc-bg)', padding: '20px 24px 10px' }, body: { padding: '6px 24px 24px' },
        title: { fontFamily: 'var(--sc-font-head)', fontWeight: 700, fontSize: 20 },
      },
    },
    Textarea: field,
    Select: field,
    NumberInput: field,
    Menu: { defaultProps: { radius: 'md', shadow: 'lg' }, styles: { dropdown: { border: 'none', boxShadow: 'var(--sc-menu-shadow)', padding: 6 } } },
    Tooltip: { defaultProps: { withArrow: true } },
    Badge: { defaultProps: { radius: 'xl', variant: 'light' } },
    Notification: { defaultProps: { closeButtonProps: { 'aria-label': 'Close this message' } }, styles: { description: { color: 'var(--sc-ink-2)' } } },
    Checkbox: { defaultProps: { radius: 'xs' } }, // sm is already half of a small box: it would look like a radio button
    Switch: { defaultProps: { size: 'md' } },
  },
});
