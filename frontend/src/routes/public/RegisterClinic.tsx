import { useState } from 'react';
import { Link as RouterLink, useNavigate, useParams } from 'react-router';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Alert, Box, Button, Chip, Stack, TextField, Typography } from '@mui/material';
import { api, ApiError } from '../../api/client';
import type { ClinicForm, DoctorEntry, RequestStatus } from '../../api/types';
import { PublicPage } from '../../components/PublicPage';
import { Empty, ErrorNote, Loading, PageHeader, Pick, Segmented, errorText } from '../../components/ui';
import { whenIst } from '../../time/ist';
import { tokens } from '../../theme';

const HOSPITAL_KINDS = ['HOSPITAL', 'MULTI_SPECIALTY'];
const EMPTY: ClinicForm = { kind: 'CLINIC', name: '', registrationNumber: '', addressLine: '', city: '', phone: '', specialtyIds: [], doctors: [{ name: '', registrationNumber: '', specialtyId: null }], adminName: '', adminEmail: '', adminWhatsapp: '' };

/** /register-clinic: a clinic or hospital asks to join. A person at CareRelay decides. */
export function RegisterClinic() {
  const navigate = useNavigate();
  const send = useMutation({ mutationFn: (json: ClinicForm) => api<{ token: string }>('/public/clinic-requests', { method: 'POST', json }),
    onSuccess: (r) => navigate(`/clinic-request/${r.token}`, { state: { fresh: true } }) });
  return (
    <PublicPage narrow>
      <PageHeader title="Register your clinic or hospital" intro="We check the details, then you choose a password and start." />
      <RequestForm start={EMPTY} label="Send request" busy={send.isPending} error={send.error} onSend={(f) => send.mutate(f)} />
    </PublicPage>
  );
}

function RequestForm({ start, label, busy, error, onSend }: { start: ClinicForm; label: string; busy: boolean; error: unknown; onSend: (f: ClinicForm) => void }) {
  const [f, setF] = useState(start);
  const specialties = useQuery({ queryKey: ['catalogue'], queryFn: () => api<{ id: string; name: string }[]>('/public/specialties'), staleTime: Infinity });
  const multi = f.kind === 'MULTI_SPECIALTY';
  const chosen = specialties.data?.filter((s) => f.specialtyIds.includes(s.id)) ?? [];
  // One specialty for a clinic, none if it has none; a multi-specialty hospital names each one it has.
  const setKind = (kind: string) => setF({ ...f, kind, specialtyIds: kind === 'MULTI_SPECIALTY' ? f.specialtyIds : f.specialtyIds.slice(0, 1) });
  const toggle = (id: string) => {
    const on = f.specialtyIds.includes(id);
    const specialtyIds = on ? f.specialtyIds.filter((x) => x !== id) : multi ? [...f.specialtyIds, id] : [id];
    setF({ ...f, specialtyIds, doctors: f.doctors.map((d) => (d.specialtyId && !specialtyIds.includes(d.specialtyId) ? { ...d, specialtyId: null } : d)) });
  };
  const setDoctor = (i: number, change: Partial<DoctorEntry>) => setF({ ...f, doctors: f.doctors.map((d, n) => (n === i ? { ...d, ...change } : d)) });
  // Outside a multi-specialty hospital every doctor has the specialty of the place, so nobody is asked twice.
  const form: ClinicForm = { ...f, doctors: f.doctors.map((d) => ({ ...d, specialtyId: multi ? d.specialtyId : f.specialtyIds[0] ?? null })) };
  const missing = multi && f.specialtyIds.length < 2 ? 'Choose at least two specialties first.' : f.doctors.length === 0 ? 'Add at least one doctor first.'
    : multi && f.doctors.some((d) => !d.specialtyId) ? 'Choose a specialty for every doctor first.' : null;
  const problems = error instanceof ApiError ? error.fieldErrors : [];
  const field = (key: Exclude<keyof ClinicForm, 'specialtyIds' | 'doctors'>, text: string, more: object = {}) => {
    const problem = problems.find((p) => p.field === key)?.message;
    return <TextField label={text} required fullWidth value={f[key]} onChange={(e) => setF({ ...f, [key]: e.target.value })} error={!!problem} helperText={problem} {...more} />;
  };
  const group = { display: 'grid', gridTemplateColumns: { sm: '1fr 1fr' }, gap: '28px 40px' } as const;
  return (
    <Stack component="form" sx={{ gap: 6 }} onSubmit={(e) => { e.preventDefault(); onSend(form); }}>
      <Stack sx={{ gap: 3.5 }}>
        <Box><Segmented label="Kind" value={f.kind} onChange={setKind} options={[['CLINIC', 'Clinic'], ['HOSPITAL', 'Hospital'], ['MULTI_SPECIALTY', 'Multi-specialty hospital']]} /></Box>
        <Box sx={group}>
          {field('name', HOSPITAL_KINDS.includes(f.kind) ? 'Hospital name' : 'Clinic name')}
          {field('registrationNumber', 'Registration number')}
          {field('addressLine', 'Address')}
          {field('city', 'City')}
          {field('phone', 'Phone for patients', { type: 'tel' })}
        </Box>
        <Box role="group" aria-labelledby="specialties-label">
          <Typography id="specialties-label" variant="body2" color="textSecondary" sx={{ mb: 1.25 }}>{multi ? 'Specialties, choose every one you have' : 'Specialty, if there is one'}</Typography>
          <Stack direction="row" sx={{ gap: 1.25, flexWrap: 'wrap' }}>
            {specialties.data?.map((s) => {
              const on = f.specialtyIds.includes(s.id);
              return <Chip key={s.id} label={s.name} clickable onClick={() => toggle(s.id)} aria-pressed={on} color={on ? 'primary' : 'default'} variant={on ? 'filled' : 'outlined'} sx={{ height: 40, borderRadius: 99, fontSize: 16, px: 0.75 }} />;
            })}
          </Stack>
          <Typography variant="body2" color="textSecondary" sx={{ mt: 1.25 }}>{multi ? 'Patients choose the specialty first, then the doctor.' : 'Without one, patients choose the doctor directly.'}</Typography>
          <ErrorNote error={specialties.error} />
        </Box>
      </Stack>
      <Box component="fieldset" sx={{ border: 0, p: 0, m: 0, minWidth: 0 }}>
        <Typography component="legend" variant="h2" sx={{ p: 0 }}>Hospital administrator</Typography>
        <Typography color="textSecondary" sx={{ mt: 0.5, mb: 3 }}>This person signs in, books for patients and looks after doctors and hours.</Typography>
        <Box sx={group}>
          {field('adminName', 'Full name', { autoComplete: 'name' })}
          {field('adminEmail', 'Email to sign in with', { type: 'email', autoComplete: 'email' })}
          {field('adminWhatsapp', 'WhatsApp number', { type: 'tel', placeholder: '98765 43210', slotProps: { inputLabel: { shrink: true } } })}
        </Box>
      </Box>
      <Box component="fieldset" sx={{ border: 0, p: 0, m: 0, minWidth: 0 }}>
        <Typography component="legend" variant="h2" sx={{ p: 0 }}>Doctors</Typography>
        <Typography color="textSecondary" sx={{ mt: 0.5, mb: 2.5 }}>Add every doctor who sees patients here.</Typography>
        <Box sx={{ borderTop: `1px solid ${tokens.line}` }}>
          {f.doctors.map((d, i) => {
            const problem = (key: string) => problems.find((p) => p.field === `doctors[${i}].${key}`)?.message;
            return (
              <Box key={i} role="group" aria-label={`Doctor ${i + 1}`} sx={{ display: 'grid', gap: '20px 28px', alignItems: 'end', py: 2.75, borderBottom: `1px solid ${tokens.line}`,
                gridTemplateColumns: { xs: 'minmax(0, 1fr)', sm: multi ? 'minmax(0, 1.2fr) minmax(0, 1fr) minmax(0, 1fr) auto' : 'minmax(0, 1.2fr) minmax(0, 1fr) auto' } }}>
                <TextField label="Doctor" required placeholder="Full name" value={d.name} onChange={(e) => setDoctor(i, { name: e.target.value })} error={!!problem('name')} helperText={problem('name')}
                  slotProps={{ inputLabel: { shrink: true } }} />
                <TextField label="Registration number" required value={d.registrationNumber} onChange={(e) => setDoctor(i, { registrationNumber: e.target.value })}
                  error={!!problem('registrationNumber')} helperText={problem('registrationNumber')} slotProps={{ inputLabel: { shrink: true } }} />
                {multi && <Pick label="Specialty" value={d.specialtyId ?? ''} onChange={(specialtyId) => setDoctor(i, { specialtyId })} options={[['', 'Choose'], ...chosen.map((s): [string, string] => [s.id, s.name])]} />}
                <Button variant="text" sx={{ justifySelf: 'start' }} aria-label={`Remove ${d.name || `doctor ${i + 1}`}`} onClick={() => setF({ ...f, doctors: f.doctors.filter((_, n) => n !== i) })}>Remove</Button>
              </Box>
            );
          })}
        </Box>
        <Button variant="outlined" size="small" sx={{ mt: 2.5 }} onClick={() => setF({ ...f, doctors: [...f.doctors, { name: '', registrationNumber: '', specialtyId: null }] })}>Add a doctor</Button>
      </Box>
      {!!error && <Alert severity="error">{problems.length ? 'Please check the marked fields.' : errorText(error)}</Alert>}
      <Box>
        <Button type="submit" variant="contained" disabled={busy || !!missing}>{label}</Button>
        {missing && <Typography variant="body2" color="textSecondary" sx={{ mt: 1.25 }}>{missing}</Typography>}
      </Box>
    </Stack>
  );
}

/** /clinic-request/:token: the applicant's private page, from "received" to choosing a password. */
export function ClinicRequestPage() {
  const { token } = useParams();
  const qc = useQueryClient();
  const key = ['clinicRequest', token];
  const [copied, setCopied] = useState(false);
  const status = useQuery({ queryKey: key, queryFn: () => api<RequestStatus>(`/public/clinic-requests/${token}`), refetchInterval: 30_000 });
  const resend = useMutation({ mutationFn: (json: ClinicForm) => api<RequestStatus>(`/public/clinic-requests/${token}`, { method: 'PUT', json }),
    onSuccess: (s) => qc.setQueryData(key, s) });
  const s = status.data;
  const link = <Box sx={{ bgcolor: tokens.celadon2, borderRadius: '24px', p: 3.5, mt: 5 }}>
    <Typography>Keep the link to this page. It is the only way back to your request, and it is private.</Typography>
    <Button variant="outlined" size="small" sx={{ mt: 2 }} onClick={() => navigator.clipboard?.writeText(window.location.href).then(() => setCopied(true))}>{copied ? 'Link copied' : 'Copy the link'}</Button>
  </Box>;
  return (
    <PublicPage narrow>
      {status.isLoading && <Loading />}
      {status.isError && (status.error instanceof ApiError && status.error.status === 404
        ? <Empty title="This link does not work any more">Ask CareRelay for a new one. If you already chose a password, <RouterLink to="/login">sign in</RouterLink>.</Empty>
        : <ErrorNote error={status.error} onRetry={() => status.refetch()} />)}
      {s?.status === 'PENDING' && <>
        <PageHeader title="We have your request" intro={`${s.form.name}, sent ${whenIst(s.submittedAt)}. We check the details and answer on this page.`} />
        {link}
      </>}
      {s?.status === 'NEEDS_INFO' && <>
        <PageHeader title="We need one more thing" intro={s.note} />
        <RequestForm start={s.form} label="Send again" busy={resend.isPending} error={resend.error} onSend={(f) => resend.mutate(f)} />
      </>}
      {s?.status === 'REJECTED' && <PageHeader title="We could not approve this request" intro={s.note} />}
      {s?.status === 'APPROVED' && (s.passwordSet
        ? <><PageHeader title={`${s.form.name} is ready`} intro={`Sign in with ${s.form.adminEmail}.`} /><Button variant="contained" component={RouterLink} to="/login">Sign in</Button></>
        : <ChoosePassword token={token!} status={s} onDone={() => qc.invalidateQueries({ queryKey: key })} />)}
    </PublicPage>
  );
}

function ChoosePassword({ token, status, onDone }: { token: string; status: RequestStatus; onDone: () => void }) {
  const [password, setPassword] = useState('');
  const [again, setAgain] = useState('');
  const save = useMutation({ mutationFn: () => api(`/public/clinic-requests/${token}/password`, { method: 'POST', json: { password } }), onSuccess: onDone });
  const differ = again !== '' && again !== password;
  return <>
    <PageHeader title={`${status.form.name} is approved`} intro="Choose a password to finish. Your doctors are already in, so next you set their hours." />
    <Stack component="form" sx={{ gap: 3.5, maxWidth: 400 }} onSubmit={(e) => { e.preventDefault(); save.mutate(); }}>
      <TextField label="Email" value={status.form.adminEmail} slotProps={{ input: { readOnly: true } }} autoComplete="username" />
      <TextField label="Password" type="password" required autoComplete="new-password" helperText="8 characters or more" value={password} onChange={(e) => setPassword(e.target.value)} />
      <TextField label="Password again" type="password" required autoComplete="new-password" value={again} onChange={(e) => setAgain(e.target.value)} error={differ} helperText={differ && 'Passwords do not match'} />
      {save.isError && <Alert severity="error">{errorText(save.error)}</Alert>}
      <Button type="submit" variant="contained" disabled={save.isPending || password.length < 8 || again !== password}>Save password</Button>
    </Stack>
  </>;
}
