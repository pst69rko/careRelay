import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Alert, Box, Button, Stack, TextField, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { ClinicRequest } from '../../api/types';
import { useAction } from '../../api/useAction';
import { say } from '../../components/toast';
import { Empty, ErrorNote, Facts, Loading, PageHeader, Row, Rows, Segmented, SidePanel, Status, errorText } from '../../components/ui';
import { shortWhen } from '../../time/ist';
import { KIND, requestWord } from '../../words';

type Filter = 'PENDING' | 'NEEDS_INFO' | 'APPROVED' | 'REJECTED';
const EMPTY: Record<Filter, string> = { PENDING: 'No requests to decide', NEEDS_INFO: 'Not waiting for any clinic', APPROVED: 'Nothing approved yet', REJECTED: 'Nothing turned down' };

/** /platform/requests: clinics and hospitals that want to join. */
export function Requests() {
  const [status, setStatus] = useState<Filter>('PENDING');
  const [open, setOpen] = useState<string | null>(null);
  const list = useQuery({ queryKey: ['requests', status], queryFn: () => api<ClinicRequest[]>(`/platform/requests?status=${status}`), refetchInterval: 60_000 });
  return (
    <>
      <PageHeader tight title="Requests" />
      <Segmented label="Show" value={status} onChange={setStatus} options={[['PENDING', 'To decide'], ['NEEDS_INFO', 'Asked for more'], ['APPROVED', 'Approved'], ['REJECTED', 'Not approved']]} />
      {list.isLoading && <Loading />}
      <ErrorNote error={list.error} onRetry={() => list.refetch()} />
      {list.data?.length === 0 && <Empty title={EMPTY[status]} />}
      <Rows open label="Requests">
        {list.data?.map((r) => (
          <Row key={r.id}>
            <Box sx={{ flex: '1 1 320px' }}>
              <Typography variant="h2" sx={{ fontSize: 24 }}>{r.form.name}</Typography>
              <Typography color="textSecondary">{[`${KIND[r.form.kind]} in ${r.form.city}`, `${r.form.doctors.length} ${r.form.doctors.length === 1 ? 'doctor' : 'doctors'}`, ...r.specialties].join(', ')}</Typography>
            </Box>
            <Typography color="textSecondary">Sent {shortWhen(r.submittedAt)}</Typography>
            <Button variant={status === 'PENDING' ? 'contained' : 'outlined'} size="small" onClick={() => setOpen(r.id)} aria-label={`Open ${r.form.name}`}>{status === 'PENDING' ? 'Review' : 'Open'}</Button>
          </Row>
        ))}
      </Rows>
      {open && <RequestPanel id={open} onClose={() => setOpen(null)} />}
    </>
  );
}

function RequestPanel({ id, onClose }: { id: string; onClose: () => void }) {
  const request = useQuery({ queryKey: ['request', id], queryFn: () => api<ClinicRequest>(`/platform/requests/${id}`) });
  const catalogue = useQuery({ queryKey: ['catalogue'], queryFn: () => api<{ id: string; name: string }[]>('/public/specialties'), staleTime: Infinity });
  const [asking, setAsking] = useState<'ASK' | 'REJECT' | null>(null);
  const [note, setNote] = useState('');
  const decide = useAction({ invalidate: [['requests'], ['request', id], ['clinics']] });
  const newLink = useAction<{ token: string }>({ invalidate: [['request', id]] });
  const r = request.data;
  if (!r) return <SidePanel title="Request" onClose={onClose}>{request.isError ? <ErrorNote error={request.error} /> : <Loading />}</SidePanel>;
  const send = (decision: string, done: string) => decide.mutate({ path: `/platform/requests/${id}/decision`, json: { decision, note: note.trim() || null, version: r.version } },
    { onSuccess: () => { say(done); setAsking(null); setNote(''); }, onError: () => request.refetch() });
  const canDecide = r.status === 'PENDING' || r.status === 'NEEDS_INFO';
  const f = r.form;
  return (
    <SidePanel title={f.name} onClose={onClose} width={560}>
      {r.warnings.length > 0 && <Alert severity="warning" sx={{ mt: 3 }}>{r.warnings.map((w) => <div key={w}>{w}.</div>)}</Alert>}
      <Facts rows={[
        ['Status', <Status key="s" word={requestWord(r.status)} />],
        ['Kind', KIND[f.kind]], ['Registration', f.registrationNumber], ['Address', `${f.addressLine}, ${f.city}`], ['Phone', f.phone], ['Specialties', r.specialties.join(', ') || 'None given'],
        ['Administrator', <>{f.adminName}<br />{f.adminEmail}<br />{f.adminWhatsapp}</>],
        ...(r.note ? [['Your note', r.note] as [string, string]] : []),
        ...(r.status === 'APPROVED' ? [['Sign-in', r.passwordSet ? 'Password chosen' : 'Password not chosen yet'] as [string, string]] : []),
      ]} />
      <Typography variant="h3" sx={{ mb: 1 }}>Doctors</Typography>
      <Rows label="Doctors">
        {f.doctors.map((d, i) => (
          <Row key={i} sx={{ py: 1.25, justifyContent: 'space-between' }}>
            <Box><Typography>{d.name}</Typography><Typography variant="body2" color="textSecondary">{catalogue.data?.find((s) => s.id === d.specialtyId)?.name}</Typography></Box>
            <Typography color="textSecondary">{d.registrationNumber}</Typography>
          </Row>
        ))}
      </Rows>
      <Box sx={{ height: 28, flex: 'none' }} />
      {decide.isError && <Alert severity="error" sx={{ mb: 2 }}>{errorText(decide.error)}</Alert>}
      {canDecide && !asking && (
        <Stack sx={{ gap: 1.5 }}>
          <Typography variant="body2" color="textSecondary">Check the registration numbers with the issuing authority before you approve.</Typography>
          <Button variant="contained" disabled={decide.isPending} onClick={() => send('APPROVE', `${f.name} is approved. Its private page now asks for a password.`)}>Approve</Button>
          {r.status === 'PENDING' && <Button variant="outlined" onClick={() => setAsking('ASK')}>Ask for more information</Button>}
          <Button variant="text" color="error" sx={{ alignSelf: 'center' }} onClick={() => setAsking('REJECT')}>Do not approve</Button>
        </Stack>
      )}
      {asking && (
        <Stack component="form" sx={{ gap: 3 }} onSubmit={(e) => { e.preventDefault(); send(asking, asking === 'ASK' ? 'The clinic sees your question on its page.' : 'Request closed.'); }}>
          <TextField label={asking === 'ASK' ? 'What do you need from them?' : 'Why not?'} required autoFocus multiline value={note} onChange={(e) => setNote(e.target.value)}
            helperText="The clinic reads this." slotProps={{ htmlInput: { maxLength: 500 } }} />
          <Stack direction="row" sx={{ gap: 1.5, flexWrap: 'wrap' }}>
            <Button type="submit" variant="contained" color={asking === 'REJECT' ? 'error' : 'primary'} disabled={decide.isPending}>{asking === 'ASK' ? 'Send question' : 'Do not approve'}</Button>
            <Button variant="outlined" onClick={() => setAsking(null)}>Go back</Button>
          </Stack>
        </Stack>
      )}
      {r.status !== 'REJECTED' && !asking && (
        <Box sx={{ mt: 3 }}>
          <Button variant="text" disabled={newLink.isPending} onClick={() => newLink.mutate({ path: `/platform/requests/${id}/link` })}>
            {r.status === 'APPROVED' ? 'Make a link to choose a new password' : 'Make a new private link'}</Button>
          {newLink.data && <TextField fullWidth label="Send this to the administrator yourself. The old link has stopped working." value={`${window.location.origin}/clinic-request/${newLink.data.token}`}
            slotProps={{ input: { readOnly: true }, htmlInput: { onFocus: (e: React.FocusEvent<HTMLInputElement>) => e.target.select() } }} sx={{ mt: 1 }} />}
          <ErrorNote error={newLink.error} />
        </Box>
      )}
    </SidePanel>
  );
}
