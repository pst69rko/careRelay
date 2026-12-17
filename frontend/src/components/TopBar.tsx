import { AppBar, Badge, Box, Button, Toolbar, Typography } from '@mui/material';
import { NavLink, Outlet, useNavigate } from 'react-router';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { api, setAccessToken } from '../api/client';
import type { Inbox } from '../api/types';
import { useLiveUpdates } from '../live/useLiveUpdates';
import { useMe } from '../auth/useMe';
import { tokens } from '../theme';

export function Layout() {
  const { data: me } = useMe();
  const qc = useQueryClient();
  const navigate = useNavigate();

  useLiveUpdates(!!me);
  const inbox = useQuery({ queryKey: ['inbox'], queryFn: () => api<Inbox>('/inbox'), enabled: !!me, refetchInterval: 60_000 });
  const unread = inbox.data?.unreadCount ?? 0;

  const links: { to: string; label: string }[] = [];
  if (me?.role === 'PATIENT') {
    links.push({ to: '/visits', label: 'My visits' }, { to: '/find', label: 'Find a time' }, { to: '/waitlist', label: 'Waiting list' });
  }
  if (me?.role === 'DOCTOR') {
    links.push({ to: '/doctor/today', label: 'Today' }, { to: '/doctor/schedule', label: 'My schedule' }, { to: '/doctor/block', label: 'Block time' });
  }
  if (me?.role === 'ADMIN') {
    links.push(
      { to: '/admin/board', label: 'Front desk' }, { to: '/admin/tasks', label: 'Calls' }, { to: '/admin/cases', label: 'Cases' },
      { to: '/admin/vacancies', label: 'Openings' }, { to: '/admin/walkins', label: 'Walk-ins' },
      { to: '/admin/schedules', label: 'Schedules' }, { to: '/admin/absences', label: 'Block time' },
      { to: '/admin/reports', label: 'Reports' }, { to: '/admin/experiments', label: 'Simulation' },
      { to: '/admin/ops', label: 'Ops' }, { to: '/admin/clinic', label: 'Clinic' },
    );
  }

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
          <Box component="nav" aria-label="Main" sx={{ display: 'flex', gap: 0.25, flex: 1, flexWrap: 'wrap' }}>
            {links.map((l) => (
              <Button key={l.to} component={NavLink} to={l.to} color="inherit" size="small"
                sx={{ whiteSpace: 'nowrap', px: 1.25, minWidth: 0, '&.active': { bgcolor: tokens.brand2, color: tokens.brand } }}>
                {l.label}
              </Button>
            ))}
          </Box>
          {me && (
            <Box sx={{ display: 'flex', alignItems: 'center', gap: 1.5 }}>
              <Button component={NavLink} to="/inbox" color="inherit" aria-label={`Inbox, ${unread} unread`}>
                <Badge color="secondary" badgeContent={unread}>Inbox</Badge>
              </Button>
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
