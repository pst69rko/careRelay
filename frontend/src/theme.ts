import { createTheme } from '@mui/material/styles';

/**
 * Colours and type of the approved redesign: celadon porcelain ground, pine for the brand and primary actions, and
 * one accent (rosewood) kept for deadlines and for actions that cannot be undone.
 */
export const tokens = {
  mist: '#EFF3F0',
  paper: '#FCFDFC',
  ink: '#12241E',
  ink2: '#4B5E56',
  line: '#D2DDD6',
  edge: '#A9BCB2',
  rule: '#93AA9E',
  pine: '#1B4438',
  pine2: '#10302A',
  celadon: '#CBDDD2',
  celadon2: '#E0EAE4',
  onPine: '#C3D8CC',
  rose: '#8A2C48',
  rose2: '#F3E3E7',
};

export const DISPLAY = '"Marcellus", "Optima", "Candara", serif';
const TEXT = '"Hanken Grotesk Variable", "Hanken Grotesk", "Segoe UI", system-ui, sans-serif';
const focusRing = { outline: `2px solid ${tokens.rose}`, outlineOffset: 3 };
const heading = { fontFamily: DISPLAY, fontWeight: 400, textWrap: 'balance' as const };

export const theme = createTheme({
  palette: {
    primary: { main: tokens.pine, dark: tokens.pine2 },
    secondary: { main: tokens.rose },
    error: { main: tokens.rose },
    success: { main: tokens.pine },
    text: { primary: tokens.ink, secondary: tokens.ink2 },
    background: { default: tokens.mist, paper: tokens.paper },
    divider: tokens.line,
  },
  shape: { borderRadius: 12 },
  typography: {
    fontFamily: TEXT,
    h1: { ...heading, fontSize: 'clamp(2.375rem, 5vw, 3.25rem)', lineHeight: 1.08, letterSpacing: '-0.015em' },
    h2: { ...heading, fontSize: '1.75rem', lineHeight: 1.2, letterSpacing: '-0.005em' },
    h3: { ...heading, fontSize: '1.3125rem', lineHeight: 1.3 },
    body1: { fontSize: '1rem', lineHeight: 1.5 },
    body2: { fontSize: '0.875rem', lineHeight: 1.5 },
    button: { textTransform: 'none', fontWeight: 500, fontSize: '1rem' },
  },
  components: {
    MuiButtonBase: { defaultProps: { disableRipple: true }, styleOverrides: { root: { fontFamily: TEXT, fontSize: '1rem', lineHeight: 1.5 } } },
    MuiButton: {
      defaultProps: { disableElevation: true },
      styleOverrides: {
        root: {
          borderRadius: 999, minHeight: 48, paddingInline: 24, whiteSpace: 'nowrap',
          '&:focus-visible': focusRing,
          '&.MuiButton-contained.Mui-disabled': { backgroundColor: tokens.celadon2, color: tokens.ink2 },
          variants: [
            { props: { size: 'small' }, style: { minHeight: 44, paddingInline: 18, fontSize: '0.9375rem' } },
            { props: { variant: 'outlined', color: 'primary' }, style: {
              color: tokens.ink, borderColor: tokens.edge, '&:hover': { backgroundColor: tokens.celadon2, borderColor: tokens.edge } } },
            { props: { variant: 'text' }, style: {
              paddingInline: 0, minWidth: 0, minHeight: 44, borderRadius: 4, color: tokens.ink, textDecoration: 'underline',
              textDecorationColor: tokens.rule, textDecorationThickness: 1, textUnderlineOffset: 5,
              '&:hover': { backgroundColor: 'transparent', textDecoration: 'underline', textDecorationColor: 'currentColor' } } },
            { props: { variant: 'text', color: 'error' }, style: { color: tokens.rose } },
          ],
        },
      },
    },
    MuiIconButton: { styleOverrides: { root: { width: 44, height: 44, color: tokens.ink, '&:focus-visible': focusRing } } },
    MuiLink: { styleOverrides: { root: {
      color: tokens.ink, fontWeight: 500, textDecorationColor: tokens.rule, textUnderlineOffset: 5, '&:focus-visible': focusRing } } },
    MuiTextField: { defaultProps: { variant: 'standard' } },
    MuiInputLabel: { styleOverrides: { root: { color: tokens.ink2 } } },
    MuiInput: {
      styleOverrides: {
        root: {
          fontSize: '1.125rem', minHeight: 40,
          '&::before': { borderBottomColor: tokens.rule },
          '&:hover:not(.Mui-disabled, .Mui-error)::before': { borderBottomWidth: 1, borderBottomColor: tokens.ink },
        },
      },
    },
    MuiSelect: { styleOverrides: { select: { '&:focus': { backgroundColor: 'transparent' } } } },
    MuiMenu: { styleOverrides: { paper: {
      borderRadius: 24, padding: 8, marginTop: 8, boxShadow: '0 24px 64px -16px rgba(16,48,42,.34), 0 0 0 1px rgba(16,48,42,.06)' } } },
    MuiMenuItem: { styleOverrides: { root: {
      borderRadius: 14, minHeight: 48, '&.Mui-selected, &.Mui-selected:hover': { backgroundColor: tokens.celadon2 } } } },
    MuiPaper: { defaultProps: { elevation: 0 } },
    MuiDialog: { styleOverrides: { paper: {
      borderRadius: 28, padding: 'clamp(20px, 5vw, 40px)', margin: 16, boxShadow: '0 32px 80px -20px rgba(10,30,25,.5)' } } },
    MuiBackdrop: { styleOverrides: { root: { '&:not(.MuiBackdrop-invisible)': { backgroundColor: 'rgba(16,40,34,.38)' } } } },
    MuiAlert: { styleOverrides: { root: {
      borderRadius: 20, padding: '10px 24px', fontSize: '1rem', alignItems: 'center', '& .MuiAlert-icon': { color: 'inherit' },
      variants: [
        { props: { severity: 'error' }, style: { backgroundColor: tokens.rose2, color: tokens.rose } },
        { props: { severity: 'warning' }, style: { backgroundColor: tokens.rose2, color: tokens.rose } },
        { props: { severity: 'success' }, style: { backgroundColor: tokens.celadon2, color: tokens.ink } },
        { props: { severity: 'info' }, style: { backgroundColor: tokens.celadon2, color: tokens.ink } },
      ],
    } } },
    MuiToggleButtonGroup: { styleOverrides: { root: {
      flexWrap: 'wrap', backgroundColor: tokens.celadon2, borderRadius: 26, padding: 4 } } },
    MuiToggleButton: { styleOverrides: { root: {
      border: 0, minHeight: 44, padding: '0 20px', fontSize: '0.9375rem', color: tokens.ink2, borderRadius: '999px !important',
      '&.Mui-selected, &.Mui-selected:hover': { backgroundColor: tokens.paper, color: tokens.ink, boxShadow: '0 1px 4px rgba(18,36,30,.12)' },
      '&:focus-visible': focusRing } } },
    MuiTableCell: { styleOverrides: {
      root: { borderBottomColor: tokens.line, padding: '18px 20px 18px 0', fontSize: '1rem' },
      head: { color: tokens.ink2, fontSize: '0.875rem', fontWeight: 400, padding: '0 20px 12px 0' },
    } },
    MuiSwitch: { styleOverrides: {
      root: { width: 44, height: 26, padding: 0, marginRight: 12 },
      switchBase: { padding: 3, '&.Mui-checked': { transform: 'translateX(18px)', color: '#fff',
        '& + .MuiSwitch-track': { backgroundColor: tokens.pine, opacity: 1 } },
      '&.Mui-focusVisible + .MuiSwitch-track': focusRing },
      thumb: { width: 20, height: 20, boxShadow: 'none', color: '#fff' },
      track: { borderRadius: 99, backgroundColor: '#74897F', opacity: 1 },
    } },
  },
});
