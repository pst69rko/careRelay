import { useState } from 'react';
import { Link as RouterLink, useNavigate, useSearchParams } from 'react-router';
import { useMutation, useQuery } from '@tanstack/react-query';
import { Alert, Box, Button, Link, Stack, TextField, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { PatientSummary } from '../../api/types';
import { PatientDetails, isComplete, useSavedPatient, type PatientChoice } from '../../components/PatientPicker';
import { say } from '../../components/toast';
import { Empty, ErrorNote, Loading, PageHeader, Row, Rows, SidePanel, errorText } from '../../components/ui';
import { shortDay } from '../../time/ist';

/** /admin/patients: everyone this clinic has seen or booked. Another clinic's patients never appear here. */
export function Patients() {
  const [params, setParams] = useSearchParams();
  const q = params.get('q') ?? '';
  const [adding, setAdding] = useState(false);
  const navigate = useNavigate();
  const found = useQuery({ queryKey: ['patients', q], placeholderData: (old) => old,
    queryFn: () => api<PatientSummary[]>('/admin/patients' + (q ? `?q=${encodeURIComponent(q)}` : '')) });
  return (
    <>
      <PageHeader title="Patients" actions={<Button variant="contained" onClick={() => setAdding(true)}>Add a patient</Button>} />
      <TextField type="search" label="Find by name or number" value={q} sx={{ width: '100%', maxWidth: 480, mb: 4 }}
        onChange={(e) => setParams(e.target.value ? { q: e.target.value } : {}, { replace: true })} />
      {found.isLoading && <Loading />}
      <ErrorNote error={found.error} onRetry={() => found.refetch()} />
      {found.data?.length === 0 && <Empty title={q ? 'Nobody found' : 'No patients yet'}>{q ? 'Check the spelling, or add them.' : 'They are added when you book for them.'}</Empty>}
      {!!found.data?.length && (
        <Rows label="Patients">
          {found.data.map((p) => (
            <Row key={p.id} sx={{ py: 2.25 }}>
              <Box sx={{ flex: '1 1 260px' }}>
                <Link component={RouterLink} to={`/admin/patients/${p.id}`} sx={{ fontSize: 19 }}>{p.alias}</Link>
                <Typography color="textSecondary">{p.whatsappNumber ?? 'No WhatsApp number'}</Typography>
              </Box>
              <Typography color="textSecondary" sx={{ flex: '0 1 220px' }}>{p.lastVisitAt ? `Last visit ${shortDay(p.lastVisitAt)}` : 'No visit yet'}</Typography>
              <Typography sx={{ flex: '0 1 200px' }}>{p.nextVisitAt && `Next ${shortDay(p.nextVisitAt)}`}</Typography>
            </Row>
          ))}
        </Rows>
      )}
      {found.data?.length === 30 && <Typography color="textSecondary" sx={{ mt: 3 }}>Showing the first 30. Type a name to narrow it down.</Typography>}
      {adding && <EditPatient onClose={() => setAdding(false)} onSaved={(p) => navigate(`/admin/patients/${p.id}`)} />}
    </>
  );
}

export function EditPatient({ patient, onClose, onSaved }: { patient?: PatientSummary; onClose: () => void; onSaved: (p: PatientSummary) => void }) {
  const [who, setWho] = useState<Extract<PatientChoice, { kind: 'details' }>>({ kind: 'details', id: patient?.id, fullName: patient?.alias ?? '',
    whatsappNumber: patient?.whatsappNumber ?? '', consent: patient?.messages === 'ON' });
  const saved = useSavedPatient();
  const save = useMutation({ mutationFn: () => saved(who), onSuccess: (p) => { say(patient ? 'Changes saved.' : `${p.alias} is on your list.`); onClose(); onSaved(p); } });
  return (
    <SidePanel title={patient ? 'Edit details' : 'Add a patient'} onClose={onClose}>
      <Stack component="form" sx={{ gap: 3.5, mt: 4 }} onSubmit={(e) => { e.preventDefault(); save.mutate(); }}>
        <PatientDetails value={who} onChange={setWho} />
        {patient?.messages === 'STOPPED' && <Alert severity="info">This patient sent STOP. Only they can start messages again, by sending START.</Alert>}
        {save.isError && <Alert severity="error">{errorText(save.error)}</Alert>}
        <Button type="submit" variant="contained" disabled={save.isPending || !isComplete(who)}>{patient ? 'Save changes' : 'Add patient'}</Button>
      </Stack>
    </SidePanel>
  );
}
