import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Alert, Box, Button, MenuItem, Paper, Stack, TextField, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { Doctor, Specialty } from '../../api/types';
import { useAction } from '../../api/useAction';
import { PageHeader, errorText } from '../../components/ui';

interface Location { id: string; name: string; addressLine: string | null }

/** /admin/clinic (F04-F06): specialties, locations and doctor profiles (each doctor gets a sign-in). */
export function ClinicSetup() {
  const specialties = useQuery({ queryKey: ['specialties'], queryFn: () => api<Specialty[]>('/specialties') });
  const locations = useQuery({ queryKey: ['locations'], queryFn: () => api<Location[]>('/locations') });
  const doctors = useQuery({ queryKey: ['doctors', ''], queryFn: () => api<Doctor[]>('/doctors') });
  const save = useAction({ invalidate: [['specialties'], ['locations'], ['doctors']] });
  const [spec, setSpec] = useState('');
  const [loc, setLoc] = useState('');
  const [doc, setDoc] = useState({ login: '', password: '', displayName: '', specialtyId: '', defaultLocationId: '' });

  return (
    <>
      <PageHeader title="Clinic setup" intro="Fictional data only. Doctor accounts sign in with the login and password set here." />
      {save.isError && <Alert severity="error" sx={{ mb: 2 }}>{errorText(save.error)}</Alert>}
      <Box sx={{ display: 'grid', gap: 3, gridTemplateColumns: { md: '1fr 1fr' } }}>
        <Paper sx={{ p: 2.5 }}>
          <Typography variant="h2">Specialties</Typography>
          <ul>{specialties.data?.map((s) => <li key={s.id}>{s.name}{!s.active && ' (inactive)'}</li>)}</ul>
          <Stack direction="row" component="form" sx={{ gap: 1 }}
            onSubmit={(e) => { e.preventDefault(); save.mutate({ path: '/specialties', json: { name: spec } }); setSpec(''); }}>
            <TextField size="small" label="New specialty" value={spec} onChange={(e) => setSpec(e.target.value)} required />
            <Button type="submit" variant="outlined">Add</Button>
          </Stack>
        </Paper>
        <Paper sx={{ p: 2.5 }}>
          <Typography variant="h2">Locations</Typography>
          <ul>{locations.data?.map((l) => <li key={l.id}>{l.name}{l.addressLine && ` · ${l.addressLine}`}</li>)}</ul>
          <Stack direction="row" component="form" sx={{ gap: 1 }}
            onSubmit={(e) => { e.preventDefault(); save.mutate({ path: '/locations', json: { name: loc } }); setLoc(''); }}>
            <TextField size="small" label="New location" value={loc} onChange={(e) => setLoc(e.target.value)} required />
            <Button type="submit" variant="outlined">Add</Button>
          </Stack>
        </Paper>
      </Box>
      <Paper sx={{ p: 2.5, mt: 3 }}>
        <Typography variant="h2">Doctors</Typography>
        <ul>{doctors.data?.map((d) => <li key={d.id}>{d.displayName} · {d.specialty} · {d.location}</li>)}</ul>
        <Stack direction="row" component="form" sx={{ gap: 1, flexWrap: 'wrap' }}
          onSubmit={(e) => { e.preventDefault(); save.mutate({ path: '/doctors', json: doc }); }}>
          <TextField size="small" label="Display name" value={doc.displayName} onChange={(e) => setDoc({ ...doc, displayName: e.target.value })} required />
          <TextField size="small" label="Login" value={doc.login} onChange={(e) => setDoc({ ...doc, login: e.target.value })} required />
          <TextField size="small" type="password" label="Password (8+)" value={doc.password} onChange={(e) => setDoc({ ...doc, password: e.target.value })} required />
          <TextField select size="small" label="Specialty" value={doc.specialtyId} sx={{ minWidth: 160 }}
            onChange={(e) => setDoc({ ...doc, specialtyId: e.target.value })}>
            {specialties.data?.map((s) => <MenuItem key={s.id} value={s.id}>{s.name}</MenuItem>) ?? []}
          </TextField>
          <TextField select size="small" label="Location" value={doc.defaultLocationId} sx={{ minWidth: 160 }}
            onChange={(e) => setDoc({ ...doc, defaultLocationId: e.target.value })}>
            {locations.data?.map((l) => <MenuItem key={l.id} value={l.id}>{l.name}</MenuItem>) ?? []}
          </TextField>
          <Button type="submit" variant="contained">Add doctor</Button>
        </Stack>
      </Paper>
    </>
  );
}
