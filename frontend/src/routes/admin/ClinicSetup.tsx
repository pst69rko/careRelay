import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Alert, Box, Button, FormControlLabel, Stack, Switch, TextField, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { ClinicLocation, Doctor, Specialty } from '../../api/types';
import { useAction } from '../../api/useAction';
import { say } from '../../components/toast';
import { ErrorNote, Loading, PageHeader, Pick, Row, Rows, SectionTabs, SidePanel, errorText } from '../../components/ui';

export const SETTINGS_TABS = [{ to: '/admin/clinic', label: 'Doctors' }, { to: '/admin/hours', label: 'Hours and time off' }, { to: '/admin/reports', label: 'Performance' },
  { to: '/admin/experiments', label: 'Policy simulation' }, { to: '/admin/ops', label: 'Operations' }];

type Editing = { kind: 'doctor'; item?: Doctor } | { kind: 'specialty'; item?: Specialty } | { kind: 'location'; item?: ClinicLocation };

/** /admin/clinic (F04-F06): doctors, specialties and locations. A doctor needs no sign-in to be booked. Fictional data only. */
export function ClinicSetup() {
  const specialties = useQuery({ queryKey: ['specialties'], queryFn: () => api<Specialty[]>('/specialties') });
  const locations = useQuery({ queryKey: ['locations'], queryFn: () => api<ClinicLocation[]>('/locations') });
  const doctors = useQuery({ queryKey: ['doctors', ''], queryFn: () => api<Doctor[]>('/doctors') });
  const [editing, setEditing] = useState<Editing | null>(null);
  const inactive = (active: boolean) => (active ? '' : ', not active');
  const inSpecialty = (id: string) => { const n = doctors.data?.filter((d) => d.specialtyId === id).length ?? 0; return `${n} ${n === 1 ? 'doctor' : 'doctors'}`; };

  return (
    <>
      <PageHeader tight title="Settings" />
      <SectionTabs items={SETTINGS_TABS} />
      {doctors.isLoading && <Loading />}
      <ErrorNote error={doctors.error ?? specialties.error ?? locations.error} />
      <Group title="Doctors" add="Add a doctor" onAdd={() => setEditing({ kind: 'doctor' })}
        items={doctors.data?.map((d) => ({ id: d.id, name: d.displayName, sub: [d.specialty, d.location, `${d.defaultDurationMinutes}-minute times`, !d.hasSignIn && 'no sign-in', !d.active && 'not active'].filter(Boolean).join(', '),
          edit: () => setEditing({ kind: 'doctor', item: d }) }))} />
      <Box sx={{ display: 'grid', gridTemplateColumns: { xs: 'minmax(0, 1fr)', md: '1fr 1fr' }, gap: '56px 72px', mt: 8 }}>
        <Group title="Specialties" add="Add a specialty" onAdd={() => setEditing({ kind: 'specialty' })}
          items={specialties.data?.map((s) => ({ id: s.id, name: s.name, sub: inSpecialty(s.id) + inactive(s.active), edit: () => setEditing({ kind: 'specialty', item: s }) }))} />
        <Group title="Locations" add="Add a location" onAdd={() => setEditing({ kind: 'location' })}
          items={locations.data?.map((l) => ({ id: l.id, name: l.name, sub: l.addressLine ?? '', edit: () => setEditing({ kind: 'location', item: l }) }))} />
      </Box>
      {editing?.kind === 'doctor' && <DoctorForm item={editing.item} specialties={specialties.data ?? []} locations={locations.data ?? []} onClose={() => setEditing(null)} />}
      {editing?.kind === 'specialty' && <SpecialtyForm item={editing.item} onClose={() => setEditing(null)} />}
      {editing?.kind === 'location' && <LocationForm item={editing.item} onClose={() => setEditing(null)} />}
    </>
  );
}

function Group({ title, add, onAdd, items }: { title: string; add: string; onAdd: () => void; items?: { id: string; name: string; sub: string; edit: () => void }[] }) {
  return (
    <Box component="section">
      <Stack direction="row" sx={{ justifyContent: 'space-between', alignItems: 'center', gap: 2, mb: 1 }}>
        <Typography variant="h2">{title}</Typography>
        <Button variant="text" onClick={onAdd}>{add}</Button>
      </Stack>
      <Rows label={title}>
        {items?.map((x) => (
          <Row key={x.id} sx={{ py: 1.75, flexWrap: 'nowrap' }}>
            <Box sx={{ flex: 1 }}><Typography sx={{ fontSize: 18 }}>{x.name}</Typography><Typography color="textSecondary">{x.sub}</Typography></Box>
            <Button variant="text" aria-label={`Edit ${x.name}`} onClick={x.edit}>Edit</Button>
          </Row>
        ))}
      </Rows>
    </Box>
  );
}

function useSave(onClose: () => void) {
  return useAction({ invalidate: [['specialties'], ['locations'], ['doctors'], ['slots']], onSuccess: () => { say('Changes saved.'); onClose(); } });
}

function DoctorForm({ item, specialties, locations, onClose }: { item?: Doctor; specialties: Specialty[]; locations: ClinicLocation[]; onClose: () => void }) {
  const save = useSave(onClose);
  const [name, setName] = useState(item?.displayName ?? '');
  const [login, setLogin] = useState('');
  const [password, setPassword] = useState('');
  const [specialtyId, setSpecialty] = useState(item?.specialtyId ?? '');
  const [defaultLocationId, setLocation] = useState(item?.locationId ?? '');
  const [registrationNumber, setRegistration] = useState(item?.registrationNumber ?? '');
  const [signIn, setSignIn] = useState(false);
  const [length, setLength] = useState(String(item?.defaultDurationMinutes ?? 30));
  const [active, setActive] = useState(item?.active ?? true);
  const common = { displayName: name, registrationNumber: registrationNumber.trim() || undefined, specialtyId: specialtyId || undefined, defaultLocationId, defaultDurationMinutes: Number(length) };
  return (
    <SidePanel title={item ? item.displayName : 'Add a doctor'} onClose={onClose}>
      <Stack component="form" sx={{ gap: 3, mt: 3.5 }} onSubmit={(e) => { e.preventDefault(); save.mutate(item
        ? { path: `/doctors/${item.id}`, method: 'PATCH', json: { ...common, active, version: item.version } }
        : { path: '/doctors', json: signIn ? { ...common, login, password } : common }); }}>
        <TextField label="Name" required value={name} onChange={(e) => setName(e.target.value)} />
        <TextField label="Registration number" value={registrationNumber} onChange={(e) => setRegistration(e.target.value)} />
        <Pick label="Specialty" value={specialtyId} onChange={setSpecialty} options={[...(item?.specialtyId ? [] : [['', 'None'] as [string, string]]), ...specialties.map((s): [string, string] => [s.id, s.name])]} />
        <Pick label="Location" value={defaultLocationId} onChange={setLocation} options={locations.map((l): [string, string] => [l.id, l.name])} />
        <Pick label="Length of one time" value={length} onChange={setLength} options={[['15', '15 minutes'], ['30', '30 minutes'], ['60', '60 minutes']]} />
        {!item && <FormControlLabel sx={{ m: 0 }} label="Give this doctor a sign-in" control={<Switch checked={signIn} onChange={(_, v) => setSignIn(v)} />} />}
        {!item && signIn && <>
          <TextField label="Email" required autoComplete="off" helperText="The doctor signs in with it." value={login} onChange={(e) => setLogin(e.target.value)} />
          <TextField label="First password" required type="password" autoComplete="new-password" helperText="8 characters or more" value={password} onChange={(e) => setPassword(e.target.value)} />
        </>}
        {item && <ActiveSwitch active={active} onChange={setActive} />}
        <Submit save={save} label={item ? 'Save changes' : 'Add doctor'} disabled={!defaultLocationId} />
      </Stack>
      {item && !item.hasSignIn && <GiveSignIn doctor={item} onClose={onClose} />}
    </SidePanel>
  );
}

/** A doctor from the registration form has no sign-in yet. The clinic can run without it. */
function GiveSignIn({ doctor, onClose }: { doctor: Doctor; onClose: () => void }) {
  const save = useSave(onClose);
  const [login, setLogin] = useState('');
  const [password, setPassword] = useState('');
  return (
    <Stack component="form" sx={{ gap: 3, mt: 6 }} onSubmit={(e) => { e.preventDefault(); save.mutate({ path: `/doctors/${doctor.id}/sign-in`, json: { login, password } }); }}>
      <Box><Typography variant="h3">Sign-in</Typography><Typography color="textSecondary" sx={{ mt: 0.5 }}>Only needed if the doctor wants to see their own day here.</Typography></Box>
      <TextField label="Email" required autoComplete="off" value={login} onChange={(e) => setLogin(e.target.value)} />
      <TextField label="First password" required type="password" autoComplete="new-password" helperText="8 characters or more" value={password} onChange={(e) => setPassword(e.target.value)} />
      {save.isError && <Alert severity="error">{errorText(save.error)}</Alert>}
      <Button type="submit" variant="outlined" disabled={save.isPending}>Create sign-in</Button>
    </Stack>
  );
}

function SpecialtyForm({ item, onClose }: { item?: Specialty; onClose: () => void }) {
  const save = useSave(onClose);
  const [name, setName] = useState(item?.name ?? '');
  const [active, setActive] = useState(item?.active ?? true);
  return (
    <SidePanel title={item ? item.name : 'Add a specialty'} onClose={onClose}>
      <Stack component="form" sx={{ gap: 3, mt: 3.5 }} onSubmit={(e) => { e.preventDefault(); save.mutate(item
        ? { path: `/specialties/${item.id}`, method: 'PATCH', json: { name, active, version: item.version } } : { path: '/specialties', json: { name } }); }}>
        <TextField label="Name" required value={name} onChange={(e) => setName(e.target.value)} />
        {item && <ActiveSwitch active={active} onChange={setActive} />}
        <Submit save={save} label={item ? 'Save changes' : 'Add specialty'} />
      </Stack>
    </SidePanel>
  );
}

function LocationForm({ item, onClose }: { item?: ClinicLocation; onClose: () => void }) {
  const save = useSave(onClose);
  const [name, setName] = useState(item?.name ?? '');
  const [addressLine, setAddress] = useState(item?.addressLine ?? '');
  return (
    <SidePanel title={item ? item.name : 'Add a location'} onClose={onClose}>
      <Stack component="form" sx={{ gap: 3, mt: 3.5 }} onSubmit={(e) => { e.preventDefault(); save.mutate(item
        ? { path: `/locations/${item.id}`, method: 'PATCH', json: { name, addressLine, version: item.version } }
        : { path: '/locations', json: { name, addressLine: addressLine || undefined } }); }}>
        <TextField label="Name" required value={name} onChange={(e) => setName(e.target.value)} />
        <TextField label="Address or floor" value={addressLine} onChange={(e) => setAddress(e.target.value)} />
        <Submit save={save} label={item ? 'Save changes' : 'Add location'} />
      </Stack>
    </SidePanel>
  );
}

function ActiveSwitch({ active, onChange }: { active: boolean; onChange: (v: boolean) => void }) {
  return <FormControlLabel sx={{ m: 0 }} label="Active" control={<Switch checked={active} onChange={(_, v) => onChange(v)} />} />;
}

function Submit({ save, label, disabled }: { save: ReturnType<typeof useSave>; label: string; disabled?: boolean }) {
  return <>
    {save.isError && <Alert severity="error">{errorText(save.error)}</Alert>}
    <Button type="submit" variant="contained" disabled={disabled || save.isPending}>{label}</Button>
  </>;
}
