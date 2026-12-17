import { AppBar, Box, Button, Toolbar, Typography } from '@mui/material';
import { NavLink, Outlet, useNavigate } from 'react-router';
import { useQueryClient } from '@tanstack/react-query';
import { api, setAccessToken } from '../api/client';
import { useMe } from '../auth/useMe';
import { tokens } from '../theme';

export function Layout() {
  const { data: me } = useMe();
  const qc = useQueryClient();
  const navigate = useNavigate();

  const links: { to: string; label: string }[] = [];
  if (me?.role === 'PATIENT' || me?.role === 'ADMIN') links.push({ to: '/find', label: 'Find a time' });
  if (me?.role === 'DOCTOR') links.push({ to: '/doctor/schedule', label: 'My schedule' });
  if (me?.role === 'ADMIN') links.push({ to: '/admin/schedules', label: 'Schedules' });

  async function signOut() {
    try {
      await api('/session', { method: 'DELETE' });
    } finally {
      setAccessToken(null);
      qc.clear();
    }
    navigate('/login');
  }

  const who = me?.profile.alias ?? me?.profile.displayName ?? me?.login;
  return (
    <>
      <a href="#main" className="skip-link">Skip to content</a>
      <AppBar position="static" color="inherit" sx={{ borderBottom: `1px solid ${tokens.line}` }}>
        <Toolbar sx={{ gap: 2, flexWrap: 'wrap', maxWidth: 1240, width: '100%', mx: 'auto' }}>
          <Typography component="span" sx={{ fontWeight: 800, fontSize: 20, color: tokens.brand, mr: 2 }}>
            CareRelay
          </Typography>
          <Box component="nav" aria-label="Main" sx={{ display: 'flex', gap: 1, flex: 1 }}>
            {links.map((l) => (
              <Button key={l.to} component={NavLink} to={l.to} color="inherit"
                sx={{ '&.active': { bgcolor: tokens.brand2, color: tokens.brand } }}>
                {l.label}
              </Button>
            ))}
          </Box>
          {me && (
            <Box sx={{ display: 'flex', alignItems: 'center', gap: 1.5 }}>
              <Typography variant="body2" color="text.secondary">
                {who} · {me.role.toLowerCase()}
              </Typography>
              <Button variant="outlined" size="small" onClick={signOut}>Sign out</Button>
            </Box>
          )}
        </Toolbar>
      </AppBar>
      <Box component="main" id="main" sx={{ maxWidth: 1240, mx: 'auto', px: 3, pt: 4, pb: 8 }}>
        <Outlet />
      </Box>
    </>
  );
}
