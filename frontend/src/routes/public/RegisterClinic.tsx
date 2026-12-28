import { useState } from 'react';
import { Link as RouterLink, useNavigate, useParams } from 'react-router';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Alert, Autocomplete, Box, Button, Stack, TextField, Typography } from '@mui/material';
import { api, ApiError } from '../../api/client';
import type { ClinicForm, RequestStatus } from '../../api/types';
import { PublicPage } from '../../components/PublicPage';
import { Empty, ErrorNote, Loading, PageHeader, Segmented, errorText } from '../../components/ui';
import { whenIst } from '../../time/ist';
import { tokens } from '../../theme';

const EMPTY: ClinicForm = { kind: 'CLINIC', name: '', registrationNumber: '', addressLine: '', city: '', phone: '', specialtyIds: [], adminName: '', adminEmail: '', adminWhatsapp: '' };

/** /register-clinic: a clinic or hospital asks to join. A person at CareRelay decides. */
export function RegisterClinic() {
  const navigate = useNavigate();
  const send = useMutation({ mutationFn: (json: ClinicForm) => api<{ token: string }>('/public/clinic-requests', { method: 'POST', json }),
    onSuccess: (r) => navigate(`/clinic-request/${r.token}`, { state: { fresh: true } }) });
  return (
    <PublicPage narrow>
      <PageHeader title="Register your clinic" intro="Tell us about the clinic or hospital and who will run it on CareRelay. We check the details, then you choose a password and start." />
      <RequestForm start={EMPTY} label="Send request" busy={send.isPending} error={send.error} onSend={(f) => send.mutate(f)} />
    </PublicPage>
  );
}

function RequestForm({ start, label, busy, error, onSend }: { start: ClinicForm; label: string; busy: boolean; error: unknown; onSend: (f: ClinicForm) => void }) {
  const [f, setF] = useState(start);
  const specialties = useQuery({ queryKey: ['catalogue'], queryFn: () => api<{ id: string; name: string }[]>('/public/specialties'), staleTime: Infinity });
  const problems = error instanceof ApiError ? error.fieldErrors : [];
  const field = (key: Exclude<keyof ClinicForm, 'specialtyIds'>, text: string, more: object = {}) => {
    const problem = problems.find((p) => p.field === key)?.message;
    return <TextField label={text} required fullWidth value={f[key]} onChange={(e) => setF({ ...f, [key]: e.target.value })} error={!!problem} helperText={problem} {...more} />;
  };
  const group = { display: 'grid', gridTemplateColumns: { sm: '1fr 1fr' }, gap: '28px 40px' } as const;
  return (
    <Stack component="form" sx={{ gap: 6 }} onSubmit={(e) => { e.preventDefault(); onSend(f); }}>
      <Stack sx={{ gap: 3.5 }}>
        <Box><Segmented label="Kind" value={f.kind} onChange={(kind) => setF({ ...f, kind })} options={[['CLINIC', 'Clinic'], ['HOSPITAL', 'Hospital']]} /></Box>
        <Box sx={group}>
          {field('name', f.kind === 'HOSPITAL' ? 'Hospital name' : 'Clinic name')}
          {field('registrationNumber', 'Registration number')}
          {field('addressLine', 'Address')}
          {field('city', 'City')}
          {field('phone', 'Phone for patients', { type: 'tel' })}
          <Autocomplete multiple options={specialties.data ?? []} getOptionLabel={(s) => s.name} value={(specialties.data ?? []).filter((s) => f.specialtyIds.includes(s.id))}
            onChange={(_, v) => setF({ ...f, specialtyIds: v.map((s) => s.id) })} disableCloseOnSelect
            renderInput={(p) => <TextField {...p} label="Specialties" required={f.specialtyIds.length === 0} />} />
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
      {!!error && <Alert severity="error">{problems.length ? 'Please check the marked fields.' : errorText(error)}</Alert>}
      <Button type="submit" variant="contained" disabled={busy || f.specialtyIds.length === 0} sx={{ alignSelf: 'flex-start' }}>{label}</Button>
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
        ? <><PageHeader title="Your clinic is ready" intro={`Sign in with ${s.form.adminEmail}.`} /><Button variant="contained" component={RouterLink} to="/login">Sign in</Button></>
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
    <PageHeader title={`${status.form.name} is approved`} intro="Choose a password to finish. Then add your doctors and their hours." />
    <Stack component="form" sx={{ gap: 3.5, maxWidth: 400 }} onSubmit={(e) => { e.preventDefault(); save.mutate(); }}>
      <TextField label="Email" value={status.form.adminEmail} slotProps={{ input: { readOnly: true } }} autoComplete="username" />
      <TextField label="Password" type="password" required autoComplete="new-password" helperText="8 characters or more" value={password} onChange={(e) => setPassword(e.target.value)} />
      <TextField label="Password again" type="password" required autoComplete="new-password" value={again} onChange={(e) => setAgain(e.target.value)} error={differ} helperText={differ && 'Passwords do not match'} />
      {save.isError && <Alert severity="error">{errorText(save.error)}</Alert>}
      <Button type="submit" variant="contained" disabled={save.isPending || password.length < 8 || again !== password}>Save password</Button>
    </Stack>
  </>;
}
