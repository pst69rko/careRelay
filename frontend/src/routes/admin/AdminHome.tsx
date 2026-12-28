import type { ReactNode } from 'react';
import { Link as RouterLink } from 'react-router';
import { useQuery } from '@tanstack/react-query';
import { Box, Button, Stack, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { Board, DisruptionCase, Doctor, Vacancy } from '../../api/types';
import { useMe } from '../../auth/useMe';
import { HospitalScene, SpecialtyIcon } from '../../components/art';
import { ErrorNote, Loading, display, onPine } from '../../components/ui';
import { dayLabel, greeting, relativeWhen, shortDay, istDate, todayIst } from '../../time/ist';
import { tokens } from '../../theme';
import { bySpecialty } from './Bookings';

const line = { display: 'flex', gap: 2, alignItems: 'center', minHeight: 84, py: 1.5, boxSizing: 'border-box', borderBottom: `1px solid ${tokens.line}`, color: tokens.ink,
  textDecoration: 'none', '&:hover': { borderBottomColor: tokens.ink }, '&:focus-visible': { outline: `2px solid ${tokens.rose}`, outlineOffset: 3 } } as const;

/** /admin/home: where the administrator arrives. The hospital, its specialties, and what needs a person. */
export function AdminHome() {
  const { data: me } = useMe();
  const today = todayIst();
  const doctors = useQuery({ queryKey: ['doctors', ''], queryFn: () => api<Doctor[]>('/doctors') });
  const board = useQuery({ queryKey: ['board', today], queryFn: () => api<Board>(`/admin/board?date=${today}`) });
  const vacancies = useQuery({ queryKey: ['vacancies'], queryFn: () => api<{ items: Vacancy[] }>('/admin/vacancies') });
  const cases = useQuery({ queryKey: ['cases', 'OPEN', null], queryFn: () => api<{ items: DisruptionCase[] }>('/cases?status=OPEN') });
  const name = me?.profile.displayName?.split(' ')[0];
  const active = doctors.data?.filter((d) => d.active) ?? [];
  const groups = bySpecialty(active);
  const fill = vacancies.data?.items.filter((v) => v.waiting > 0) ?? [];
  const away = [...new Set(cases.data?.items.map((c) => c.doctorName))];
  const days = [...new Set(cases.data?.items.map((c) => istDate(c.startAt)))].sort();
  const error = doctors.error ?? board.error ?? vacancies.error;
  const loaded = board.data && vacancies.data && cases.data;

  const todo = [
    fill.length > 0 && <Todo key="f" n={fill.length} to={`/admin/board${istDate(fill[0].startAt) === today ? '' : `?date=${istDate(fill[0].startAt)}`}`}
      title={fill.length === 1 ? 'Cancelled time with someone waiting' : 'Cancelled times with someone waiting'} sub={`${sentence(relativeWhen(fill[0].startAt))} with ${fill[0].doctorName}. Choose who to ask.`} />,
    !!board.data?.openTasks && <Todo key="c" n={board.data.openTasks} to="/admin/tasks" title={board.data.openTasks === 1 ? 'Patient to call' : 'Patients to call'} sub="They asked for a call, or a message did not arrive." />,
    !!board.data?.openCases && <Todo key="r" n={board.data.openCases} to="/admin/cases" title={board.data.openCases === 1 ? 'Visit to rebook' : 'Visits to rebook'}
      sub={away.length === 1 && days.length ? `${away[0]} cannot keep ${days.length === 1 ? shortDay(days[0]) : `${shortDay(days[0])} to ${shortDay(days.at(-1)!)}`}.` : 'The doctor cannot keep these times.'} />,
  ].filter(Boolean);

  return (
    <>
      <Box component="section" sx={{ background: { xs: `linear-gradient(#143A2F, #143A2F) bottom / 100% 26px no-repeat ${tokens.pine}`, md: `linear-gradient(#143A2F, #143A2F) bottom / 100% 41px no-repeat ${tokens.pine}` }, color: '#fff', overflow: 'hidden' }}>
        <Box sx={{ maxWidth: 1216, mx: 'auto', boxSizing: 'border-box', px: { xs: 2.5, sm: 4 }, pt: { xs: 5.5, md: 0 }, minHeight: { md: 620 }, display: 'grid',
          gridTemplateColumns: { xs: 'minmax(0, 1fr)', md: 'minmax(0, 1fr) minmax(0, 1.05fr)' }, gap: { xs: 1, md: 4 }, alignItems: 'center' }}>
          <Box>
            <Typography variant="h1" sx={{ fontSize: { xs: 46, sm: 72 } }}>{greeting()}{name && <>,<br />{name}</>}</Typography>
            <Typography sx={{ mt: 2.5, fontSize: 19, color: '#DDEBE2' }}>{[me?.clinicName, me?.clinicCity].filter(Boolean).join(', ')}<br />{dayLabel(today)}</Typography>
            <Stack direction="row" sx={{ mt: 5.5, gap: 1.5, flexWrap: 'wrap' }}>
              <Button component={RouterLink} to="/admin/bookings" variant="contained" sx={onPine}>Book an appointment</Button>
              <Button component={RouterLink} to="/admin/board" variant="outlined" sx={{ color: '#fff', borderColor: '#7FA595', '&:hover': { bgcolor: tokens.pine2, borderColor: '#7FA595' } }}>Open the front desk</Button>
            </Stack>
          </Box>
          <HospitalScene name={me?.clinicName} sx={{ display: 'block', width: { xs: 'min(460px, 100%)', md: 640 }, maxWidth: { md: 'none' }, mx: { xs: 'auto', md: 0 }, mt: { xs: 3, md: 0 }, alignSelf: 'end' }} />
        </Box>
      </Box>
      <Box sx={{ maxWidth: 1216, mx: 'auto', boxSizing: 'border-box', px: { xs: 2.5, sm: 4 }, pt: { xs: 6, sm: 9 }, pb: { xs: 9, sm: 13 } }}>
        <ErrorNote error={error} />
        <Box sx={{ display: 'grid', gridTemplateColumns: { xs: 'minmax(0, 1fr)', md: '1fr 1fr' }, gap: '56px 72px' }}>
          <Part title={groups.length > 1 ? 'Specialties' : 'Doctors'}>
            {doctors.isLoading && <Loading />}
            {groups.length > 1 ? groups.map((g) => (
              <Box key={g.name} component={RouterLink} to={`/admin/bookings?specialty=${g.id}`} sx={line}>
                <SpecialtyIcon name={g.name} />
                <span><Box component="span" sx={{ ...display, display: 'block', fontSize: 24, lineHeight: 1.3 }}>{g.name}</Box>
                  <Box component="span" sx={{ color: tokens.ink2 }}>{g.doctors.map((d) => d.displayName).join(', ')}</Box></span>
              </Box>
            )) : active.map((d) => (
              <Box key={d.id} component={RouterLink} to={`/admin/bookings?doctorId=${d.id}`} sx={line}>
                <SpecialtyIcon name={d.specialty} />
                <span><Box component="span" sx={{ ...display, display: 'block', fontSize: 24, lineHeight: 1.3 }}>{d.displayName}</Box>
                  <Box component="span" sx={{ color: tokens.ink2 }}>{d.specialty ?? d.location}</Box></span>
              </Box>
            ))}
            {doctors.data && active.length === 0 && <Typography color="textSecondary" sx={{ py: 3 }}>No doctors yet. <RouterLink to="/admin/clinic">Add the first one</RouterLink>.</Typography>}
          </Part>
          <Part title="Needs you">
            {todo}
            {loaded && todo.length === 0 && <Typography color="textSecondary" sx={{ py: 3 }}>Nothing is waiting on you.</Typography>}
          </Part>
        </Box>
      </Box>
    </>
  );
}

const sentence = (s: string) => s.charAt(0).toUpperCase() + s.slice(1);

function Part({ title, children }: { title: string; children: ReactNode }) {
  return (
    <Box component="section">
      <Typography variant="h2" sx={{ mb: 2 }}>{title}</Typography>
      <Box sx={{ borderTop: `1px solid ${tokens.line}` }}>{children}</Box>
    </Box>
  );
}

function Todo({ n, title, sub, to }: { n: number; title: string; sub: string; to: string }) {
  return (
    <Box component={RouterLink} to={to} sx={line}>
      <Box component="span" sx={{ ...display, fontSize: 34, flex: '0 0 52px', color: tokens.rose }}>{n}</Box>
      <span><Box component="span" sx={{ display: 'block', fontSize: 18 }}>{title}</Box><Box component="span" sx={{ color: tokens.ink2 }}>{sub}</Box></span>
    </Box>
  );
}
