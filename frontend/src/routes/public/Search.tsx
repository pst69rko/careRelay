import { useEffect, useState } from 'react';
import { Link as RouterLink, useParams, useSearchParams } from 'react-router';
import { useQuery } from '@tanstack/react-query';
import { Box, Button, InputBase, Link, Stack, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { ClinicHit, DoctorHit, Me } from '../../api/types';
import { useMe } from '../../auth/useMe';
import { PublicPage, usePatientApp } from '../../components/PublicPage';
import { Empty, ErrorNote, Hero, Loading, PageHeader, Pick, Row, Rows } from '../../components/ui';
import { shortWhen } from '../../time/ist';
import { tokens } from '../../theme';
import { KIND } from '../../words';

const tel = (phone: string) => `tel:${phone.replace(/[^\d+]/g, '')}`;
const place = (x: { addressLine: string | null; city: string | null }) => [x.addressLine, x.city].filter(Boolean).join(', ');

/** /search: one box for a specialty, a clinic or hospital, or a doctor. Open to everyone. */
export function Search() {
  const [params, setParams] = useSearchParams();
  const q = params.get('q') ?? '';
  const city = params.get('city') ?? '';
  const [typed, setTyped] = useState(q);
  const cities = useQuery({ queryKey: ['cities'], queryFn: () => api<string[]>('/public/cities') });
  const set = (key: string, value: string) => {
    const next = new URLSearchParams(params);
    if (value) next.set(key, value); else next.delete(key);
    setParams(next, { replace: true });
  };
  useEffect(() => { // search when the typing pauses, not on every letter
    if (typed.trim() === q) return;
    const t = setTimeout(() => set('q', typed.trim()), 300);
    return () => clearTimeout(t);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [typed]);
  const found = useQuery({ queryKey: ['search', q, city], placeholderData: (old) => old,
    queryFn: () => api<{ clinics: ClinicHit[]; doctors: DoctorHit[] }>(`/public/search?${new URLSearchParams({ q, city })}`) });

  return (
    <PublicPage>
      <Hero>
        <Typography variant="h1" sx={{ fontSize: { xs: 36, sm: 54 } }}>Find a doctor</Typography>
        <Box component="form" role="search" onSubmit={(e) => { e.preventDefault(); set('q', typed.trim()); }}
          sx={{ mt: { xs: 3, sm: 4.5 }, bgcolor: tokens.paper, color: tokens.ink, borderRadius: { xs: '24px', sm: 99 }, display: 'flex', flexWrap: { xs: 'wrap', sm: 'nowrap' }, alignItems: 'center', gap: 2, pl: 3.5, pr: { xs: 3.5, sm: 1 }, py: 1 }}>
          <InputBase fullWidth value={typed} onChange={(e) => setTyped(e.target.value)} placeholder="Specialty, clinic, hospital or doctor"
            inputProps={{ 'aria-label': 'Specialty, clinic, hospital or doctor', maxLength: 80 }} sx={{ fontSize: 19, minHeight: 48 }} />
          <Box sx={{ width: { xs: '100%', sm: 200 }, flex: 'none' }}>
            <Pick bare label="City" value={city} onChange={(v) => set('city', v)} options={[['', 'Any city'], ...(cities.data ?? []).map((c): [string, string] => [c, c])]} />
          </Box>
          <Button type="submit" variant="contained" sx={{ flex: 'none', width: { xs: '100%', sm: 'auto' } }}>Search</Button>
        </Box>
      </Hero>
      <Box aria-live="polite" sx={{ mt: 7 }}>
        {found.isLoading && <Loading label="Searching" />}
        <ErrorNote error={found.error} onRetry={() => found.refetch()} />
        {found.data?.doctors.length === 0 && <Empty title={q ? `Nothing found for “${q}”` : 'No clinics yet'}>Try the name of a specialty, such as orthopedics or skin{city && ', or choose any city'}.</Empty>}
        {!!found.data?.clinics.length && (
          <Box component="section" sx={{ mb: 7 }}>
            <Typography variant="h2" sx={{ mb: 2 }}>Clinics and hospitals</Typography>
            <Rows>
              {found.data.clinics.map((c) => (
                <Row key={c.clinicId}>
                  <Box sx={{ flex: '1 1 320px' }}>
                    <Link component={RouterLink} to={`/clinics/${c.clinicId}`} sx={{ fontSize: 20 }}>{c.name}</Link>
                    <Typography color="textSecondary">{[KIND[c.kind], place(c)].filter(Boolean).join(', ')}</Typography>
                  </Box>
                  <Typography color="textSecondary" sx={{ flex: '1 1 260px' }}>{c.specialties.join(', ')}</Typography>
                </Row>
              ))}
            </Rows>
          </Box>
        )}
        {!!found.data?.doctors.length && (
          <Box component="section">
            <Typography variant="h2" sx={{ mb: 2 }}>Doctors</Typography>
            <Rows>{found.data.doctors.map((d) => <DoctorRow key={d.doctorId} d={d} />)}</Rows>
          </Box>
        )}
      </Box>
    </PublicPage>
  );
}

function DoctorRow({ d, atClinic }: { d: DoctorHit; atClinic?: boolean }) {
  return (
    <Row sx={{ alignItems: 'center' }}>
      <Box sx={{ flex: '1 1 220px' }}>
        <Typography variant="h3" sx={{ fontSize: 23 }}>{d.doctorName}</Typography>
        <Typography color="textSecondary">{d.specialty}</Typography>
      </Box>
      {!atClinic && (
        <Box sx={{ flex: '1 1 240px' }}>
          <Link component={RouterLink} to={`/clinics/${d.clinicId}`}>{d.clinicName}</Link>
          <Typography color="textSecondary">{place(d)}</Typography>
        </Box>
      )}
      <Typography sx={{ flex: '0 1 190px' }}>{d.nextFreeAt ? <>Next free time<br />{shortWhen(d.nextFreeAt)}</> : 'No free time now'}</Typography>
      <HowToBook d={d} />
    </Row>
  );
}

/**
 * Anyone may look; who may book depends on who is asking. Staff book only at their own clinic, a patient in the app at
 * the clinic they registered with, and everybody else calls.
 */
export function waysToBook(me: Me | null | undefined, patientApp: boolean, d: { clinicId: string; doctorId: string }): { to: string; label: string } | null {
  if (me?.role === 'ADMIN' || me?.role === 'PATIENT') {
    return me.clinicId === d.clinicId ? { to: `/find?doctorId=${d.doctorId}`, label: me.role === 'ADMIN' ? 'Book for a patient' : 'Book' } : null;
  }
  return !me && patientApp ? { to: `/register?clinicId=${d.clinicId}`, label: 'Book online' } : null;
}

function HowToBook({ d }: { d: DoctorHit }) {
  const { data: me } = useMe();
  const way = waysToBook(me, usePatientApp(), d);
  return (
    <Stack direction="row" sx={{ gap: 2.5, alignItems: 'center', flexWrap: 'wrap', minWidth: { md: 250 }, justifyContent: { md: 'flex-end' } }}>
      {d.phone && way?.label !== 'Book for a patient' && <Link href={tel(d.phone)} aria-label={`Call ${d.clinicName} on ${d.phone}`}>{d.phone}</Link>}
      {way && <Button component={RouterLink} to={way.to} variant="outlined" size="small" aria-label={`${way.label}, ${d.doctorName}`}>{way.label}</Button>}
    </Stack>
  );
}

/** /clinics/:id: one clinic and its doctors. */
export function ClinicPage() {
  const { id } = useParams();
  const page = useQuery({ queryKey: ['clinicPage', id], queryFn: () => api<{ clinic: ClinicHit; doctors: DoctorHit[] }>(`/public/clinics/${id}`) });
  const c = page.data?.clinic;
  return (
    <PublicPage>
      {page.isLoading && <Loading />}
      {page.isError && <Empty title="This clinic is not listed"><Link component={RouterLink} to="/search">Search for another</Link></Empty>}
      {c && page.data && <>
        <PageHeader title={c.name} intro={[KIND[c.kind], place(c)].filter(Boolean).join(', ')}
          actions={c.phone && <Button variant="outlined" href={tel(c.phone)}>Call {c.phone}</Button>} />
        <Rows label="Doctors">{page.data.doctors.map((d) => <DoctorRow key={d.doctorId} d={d} atClinic />)}</Rows>
        {page.data.doctors.length === 0 && <Empty title="No doctors listed yet" />}
      </>}
    </PublicPage>
  );
}
