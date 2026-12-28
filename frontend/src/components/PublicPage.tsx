import type { ReactNode } from 'react';
import { Box, Button } from '@mui/material';
import { Link } from 'react-router';
import { useConfig } from '../api/useConfig';
import { useMe } from '../auth/useMe';
import { tokens } from '../theme';
import { AppHeader } from './Layout';
import { Logo } from './art';

/** The pages anyone can open: search, a clinic, and the request to join. */
export function PublicPage({ children, narrow }: { children: ReactNode; narrow?: boolean }) {
  const { data: me } = useMe();
  return (
    <>
      <a href="#main" className="skip-link">Skip to content</a>
      {me ? <AppHeader /> : <Box component="header" sx={{ borderBottom: `1px solid ${tokens.line}` }}>
        <Box sx={{ maxWidth: 1216, mx: 'auto', boxSizing: 'border-box', px: { xs: 2.5, sm: 4 }, py: 1.5, display: 'flex', flexWrap: 'wrap', alignItems: 'center', justifyContent: 'space-between', columnGap: 4 }}>
          <Box component={Link} to="/login" aria-label="CareRelay" sx={{ color: tokens.ink, textDecoration: 'none', minHeight: 44, display: 'inline-flex', alignItems: 'center',
            '&:focus-visible': { outline: `2px solid ${tokens.rose}`, outlineOffset: 3 } }}><Logo /></Box>
          <Box component="nav" aria-label="Main" sx={{ display: 'flex', alignItems: 'center', columnGap: { xs: 2.5, sm: 4 } }}>
            <Button component={Link} to="/register-clinic" variant="text" sx={{ display: { xs: 'none', sm: 'inline-flex' } }}>Register your clinic or hospital</Button>
            <Button component={Link} to="/login" variant="outlined" size="small">Sign in</Button>
          </Box>
        </Box>
      </Box>}
      <Box component="main" id="main" sx={{ maxWidth: narrow ? 800 : 1216, mx: 'auto', boxSizing: 'border-box', px: { xs: 2.5, sm: 4 }, pt: { xs: 4, sm: 7 }, pb: { xs: 9, sm: 13 } }}>
        {children}
      </Box>
    </>
  );
}

/** Whether patients can use the app at all; the clinic can run without it. */
export function usePatientApp(): boolean {
  return useConfig()?.patientApp ?? false;
}
