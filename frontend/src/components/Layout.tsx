import { useState } from 'react';
import { Box, Button, IconButton, Popover, Typography } from '@mui/material';
import { Link, NavLink, Outlet, useLocation, useNavigate } from 'react-router';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { api, setAccessToken } from '../api/client';
import type { Inbox, Me, Role } from '../api/types';
import { useLiveUpdates } from '../live/useLiveUpdates';
import { homeFor, useMe } from '../auth/useMe';
import { serverNow, whenIst } from '../time/ist';
import { tokens } from '../theme';
import { useToast } from './toast';
import { display, tabSx } from './ui';

/** Five entries at most. `also` lists the other pages that belong to an entry, so it stays marked there. */
const NAV: Record<Role, { to: string; label: string; also?: string[] }[]> = {
  PATIENT: [{ to: '/visits', label: 'Visits' }, { to: '/find', label: 'Find a time' }, { to: '/waitlist', label: 'Waiting list' }],
  DOCTOR: [{ to: '/doctor/today', label: 'Today' }, { to: '/doctor/schedule', label: 'Schedule' }, { to: '/doctor/block', label: 'Time off' }],
  ADMIN: [
    { to: '/admin/board', label: 'Front desk', also: ['/admin/walkins', '/admin/whatsapp', '/find', '/visits', '/waitlist'] },
    { to: '/admin/patients', label: 'Patients' },
    { to: '/admin/tasks', label: 'To do', also: ['/admin/cases', '/admin/vacancies'] },
    { to: '/admin/schedules', label: 'Schedules', also: ['/admin/absences'] },
    { to: '/admin/clinic', label: 'Clinic', also: ['/admin/reports', '/admin/experiments', '/admin/ops'] },
  ],
  PLATFORM_ADMIN: [{ to: '/platform/requests', label: 'Requests' }, { to: '/platform/clinics', label: 'Clinics' }],
};

export const nameOf = (me: Me | null | undefined) => me?.profile.alias ?? me?.profile.displayName ?? me?.login ?? '';

export function Layout() {
  const { data: me } = useMe();
  const { pathname } = useLocation();
  const toast = useToast();

  const atClinic = !!me && me.role !== 'PLATFORM_ADMIN'; // the platform administrator has no clinic, so no inbox either
  useLiveUpdates(atClinic);
  const inbox = useQuery({ queryKey: ['inbox'], queryFn: () => api<Inbox>('/inbox'), enabled: atClinic, refetchInterval: 60_000 });
  const unread = inbox.data?.unreadCount ?? 0;
  const narrow = pathname === '/inbox' || pathname.startsWith('/inbox/');

  return (
    <>
      <a href="#main" className="skip-link">Skip to content</a>
      <Box component="header" sx={{ borderBottom: `1px solid ${tokens.line}` }}>
        <Box sx={{ maxWidth: 1216, mx: 'auto', px: { xs: 2.5, sm: 4 }, pt: { xs: 1, md: 1.5 }, pb: { xs: 0, md: 1.5 }, display: 'flex',
          alignItems: 'center', columnGap: 5, justifyContent: 'space-between', flexWrap: { xs: 'wrap', md: 'nowrap' }, boxSizing: 'border-box' }}>
          <Box component={Link} to={me ? homeFor(me.role) : '/login'} sx={{ ...display, fontSize: 25, color: tokens.ink, textDecoration: 'none',
            minHeight: 44, display: 'inline-flex', alignItems: 'center', '&:focus-visible': { outline: `2px solid ${tokens.rose}`, outlineOffset: 3 } }}>
            CareRelay
          </Box>
          <Box component="nav" aria-label="Main" sx={{ display: 'flex', columnGap: { xs: 1.75, sm: 2.75, md: 3.5 }, flex: { xs: '1 0 100%', md: 1 },
            order: { xs: 3, md: 0 }, overflowX: 'auto' }}>
            {me && NAV[me.role].map((l) => {
              const here = l.also?.some((p) => pathname.startsWith(p));
              return (
                <Box key={l.to} component={NavLink} to={l.to} className={here ? 'active' : undefined} aria-current={here ? 'page' : undefined}
                  sx={{ ...tabSx, fontSize: { xs: 15, sm: 16 }, outlineOffset: '-2px !important' }}>{l.label}</Box>
              );
            })}
          </Box>
          {me && (
            <Box sx={{ display: 'flex', alignItems: 'center', gap: 1 }}>
              {atClinic && <IconButton component={Link} to="/inbox" aria-label={`Inbox, ${unread} unread`}>
                <svg width="22" height="22" viewBox="0 0 22 22" fill="none" stroke="currentColor" strokeWidth="1.4" aria-hidden="true">
                  <path d="M3 5.5h16v11H3zM3.5 6l7.5 6 7.5-6" />
                </svg>
                {unread > 0 && <Box component="span" sx={{ position: 'absolute', top: 7, right: 5, width: 9, height: 9, borderRadius: '50%',
                  bgcolor: tokens.rose, border: `2px solid ${tokens.mist}` }} />}
              </IconButton>}
              <Account me={me} />
            </Box>
          )}
        </Box>
      </Box>
      <Box component="main" id="main" sx={{ maxWidth: narrow ? 800 : 1216, mx: 'auto', boxSizing: 'border-box',
        px: { xs: 2.5, sm: 4 }, pt: { xs: 4.5, sm: 8 }, pb: { xs: 9, sm: 13 } }}>
        <Outlet />
      </Box>
      <Box role="status" sx={{ position: 'fixed', left: '50%', bottom: 32, transform: 'translateX(-50%)', zIndex: 1500, width: 'max-content',
        maxWidth: 'min(560px, calc(100vw - 32px))' }}>
        {toast && <Box key={toast.id} sx={{ bgcolor: tokens.pine2, color: '#fff', borderRadius: '28px', px: 3.5, py: 1.75,
          boxShadow: '0 16px 40px -12px rgba(10,30,25,.6)' }}>{toast.text}</Box>}
      </Box>
    </>
  );
}

const ROLE: Record<Role, string> = { PATIENT: 'Patient', DOCTOR: 'Doctor', ADMIN: 'Hospital administrator', PLATFORM_ADMIN: 'Platform administrator' };

function Account({ me }: { me: Me }) {
  const qc = useQueryClient();
  const navigate = useNavigate();
  const [anchor, setAnchor] = useState<HTMLElement | null>(null);
  const name = nameOf(me);

  async function signOut() {
    try {
      await api('/session', { method: 'DELETE' });
    } finally {
      setAccessToken(null);
      qc.clear();
    }
    navigate('/login');
  }

  return (
    <>
      <IconButton aria-label="Your account" aria-haspopup="dialog" aria-expanded={!!anchor} onClick={(e) => setAnchor(e.currentTarget)}
        sx={{ bgcolor: tokens.celadon, fontSize: 15, fontWeight: 600, fontFamily: 'inherit' }}>
        {name.replace(/^Dr /, '').charAt(0).toUpperCase()}
      </IconButton>
      <Popover open={!!anchor} anchorEl={anchor} onClose={() => setAnchor(null)} anchorOrigin={{ vertical: 'bottom', horizontal: 'right' }}
        transformOrigin={{ vertical: 'top', horizontal: 'right' }}
        slotProps={{ paper: { role: 'dialog', 'aria-label': 'Your account', sx: { mt: 1.5, width: 288, p: '24px 28px', borderRadius: '24px',
          boxShadow: '0 24px 64px -16px rgba(16,48,42,.34), 0 0 0 1px rgba(16,48,42,.06)' } } }}>
        <Typography variant="h3" component="p">{name}</Typography>
        <Typography variant="body2" color="textSecondary">
          {[ROLE[me.role], me.role === 'PLATFORM_ADMIN' ? null : me.profile.specialty ?? me.clinicName].filter(Boolean).join(', ')}
        </Typography>
        <Typography variant="body2" color="textSecondary" sx={{ mt: 1.5 }}>
          {whenIst(serverNow().toISOString())}. Every time you see is clinic time (IST).
        </Typography>
        <Box><Button variant="text" component={Link} to="/search" sx={{ mt: 1 }} onClick={() => setAnchor(null)}>Find a doctor anywhere</Button></Box>
        <Button variant="text" onClick={signOut}>Sign out</Button>
      </Popover>
    </>
  );
}
