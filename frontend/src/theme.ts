import { createTheme } from '@mui/material/styles';

/** Colours and type from the CareRelay mockup (violet brand, magenta focus, Atkinson Hyperlegible). */
export const tokens = {
  ink: '#1A1F36',
  ink2: '#4A5068',
  line: '#D9DCE6',
  wash: '#F5F6FA',
  paper: '#FFFFFF',
  brand: '#3B2F8F',
  brand2: '#E9E6F7',
  hot: '#C8245F',
  hot2: '#FCE7EF',
  avail: '#1F7A4A',
  avail2: '#E2F3E9',
  held: '#8A5A00',
  held2: '#FFF1D1',
  review: '#1F5FA8',
  review2: '#E3EEFA',
  block: '#8C2F39',
  block2: '#F7E4E6',
  done: '#5E6378',
  done2: '#EDEEF3',
};

export const theme = createTheme({
  palette: {
    primary: { main: tokens.brand },
    secondary: { main: tokens.hot },
    error: { main: tokens.block },
    success: { main: tokens.avail },
    text: { primary: tokens.ink, secondary: tokens.ink2 },
    background: { default: tokens.wash, paper: tokens.paper },
    divider: tokens.line,
  },
  shape: { borderRadius: 10 },
  typography: {
    fontFamily: '"Atkinson Hyperlegible Next", "Atkinson Hyperlegible", system-ui, sans-serif',
    fontSize: 15,
    h1: { fontSize: '2.5rem', fontWeight: 800, letterSpacing: '-0.02em', lineHeight: 1.05 },
    h2: { fontSize: '1.375rem', fontWeight: 800, lineHeight: 1.2 },
    h3: { fontSize: '1.0625rem', fontWeight: 700 },
    button: { textTransform: 'none', fontWeight: 700 },
  },
  components: {
    MuiButton: {
      defaultProps: { disableElevation: true },
      styleOverrides: {
        root: {
          borderRadius: 999,
          minHeight: 44,
          paddingInline: 18,
          '&:focus-visible': { outline: `3px solid ${tokens.hot}`, outlineOffset: 2 },
        },
      },
    },
    MuiPaper: {
      defaultProps: { elevation: 0 },
      styleOverrides: { root: { border: `1px solid ${tokens.line}`, borderRadius: 14 } },
    },
    MuiAppBar: { styleOverrides: { root: { border: 0, borderRadius: 0 } } },
  },
});
