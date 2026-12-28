import { useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { Autocomplete, Box, Button, Checkbox, FormControlLabel, Stack, TextField, Typography } from '@mui/material';
import { api } from '../api/client';
import type { PatientSummary } from '../api/types';

/** A patient of this clinic, or the details of one who is not on its list yet. */
export type PatientChoice =
  | { kind: 'known'; patient: PatientSummary }
  | { kind: 'details'; id?: string; fullName: string; whatsappNumber: string; consent: boolean };

export const isComplete = (c: PatientChoice | null) =>
  !!c && (c.kind === 'known' || (c.fullName.trim() !== '' && c.whatsappNumber.trim() !== ''));

/** Saves typed details first. The server gives back the same record for the same name and number, so a retry is safe. */
export function useSavedPatient() {
  const qc = useQueryClient();
  return async (c: PatientChoice): Promise<PatientSummary> => {
    if (c.kind === 'known') return c.patient;
    const { fullName, whatsappNumber, consent } = c;
    const saved = await api<PatientSummary>('/admin/patients' + (c.id ? `/${c.id}` : ''),
      { method: c.id ? 'PUT' : 'POST', json: { fullName, whatsappNumber, consent } });
    qc.invalidateQueries({ queryKey: ['patients'] });
    return saved;
  };
}

const NEW = 'NEW'; // the list covers the button under the field, so its last line does the same

/** Search by name or number, or add someone new without leaving the form. */
export function PatientPicker({ value, onChange }: { value: PatientChoice | null; onChange: (c: PatientChoice | null) => void }) {
  const [q, setQ] = useState('');
  const found = useQuery({
    queryKey: ['patients', q],
    queryFn: () => api<PatientSummary[]>('/admin/patients' + (q ? `?q=${encodeURIComponent(q)}` : '')),
  });
  if (value?.kind === 'details') {
    return (
      <Box>
        <PatientDetails value={value} onChange={onChange} />
        <Button variant="text" onClick={() => onChange(null)}>Choose another patient</Button>
      </Box>
    );
  }
  const typed = q.trim();
  const isNumber = /^[+\d\s-]{4,}$/.test(typed);
  const add = () => onChange({ kind: 'details', fullName: isNumber ? '' : typed, whatsappNumber: isNumber ? typed : '', consent: false });
  return (
    <Box>
      <Autocomplete<PatientSummary | typeof NEW> fullWidth options={[...(found.data ?? []), ...(found.data ? [NEW] as const : [])]}
        value={value?.patient ?? null} filterOptions={(x) => x} getOptionLabel={(p) => (p === NEW ? q : p.alias)}
        isOptionEqualToValue={(a, b) => a !== NEW && b !== NEW && a.id === b.id}
        // someone without a number needs one before the clinic can book
        onChange={(_, p) => p === NEW ? add() : onChange(!p ? null : p.whatsappNumber ? { kind: 'known', patient: p }
          : { kind: 'details', id: p.id, fullName: p.alias, whatsappNumber: '', consent: false })}
        onInputChange={(_, text) => setQ(text)} loading={found.isLoading}
        renderOption={({ key, ...props }, p) => (
          <Box component="li" key={key} {...props}>
            {p === NEW ? <Box sx={{ fontWeight: 600 }}>{typed && !isNumber ? `Add ${typed} as a new patient` : 'Add a new patient'}</Box>
              : <Box>{p.alias}<Typography variant="body2" color="textSecondary">{p.whatsappNumber ?? 'No WhatsApp number'}</Typography></Box>}
          </Box>
        )}
        renderInput={(params) => (
          <TextField {...params} label="Patient" placeholder="Name or number"
            slotProps={{ ...params.slotProps, inputLabel: { ...params.slotProps.inputLabel, shrink: true } }} />
        )} />
      <Button variant="text" onClick={add}>Add a new patient</Button>
    </Box>
  );
}

type Details = Extract<PatientChoice, { kind: 'details' }>;

export function PatientDetails({ value, onChange }: { value: Details; onChange: (c: Details) => void }) {
  return (
    <Stack sx={{ gap: 3 }}>
      <TextField label="Patient's full name" required value={value.fullName} onChange={(e) => onChange({ ...value, fullName: e.target.value })} />
      <TextField label="WhatsApp number" required type="tel" placeholder="98765 43210" value={value.whatsappNumber}
        slotProps={{ inputLabel: { shrink: true } }} onChange={(e) => onChange({ ...value, whatsappNumber: e.target.value })} />
      <FormControlLabel sx={{ alignItems: 'flex-start', m: 0, gap: 1 }}
        control={<Checkbox checked={value.consent} onChange={(_, v) => onChange({ ...value, consent: v })} sx={{ mt: -1.25, ml: -1.25 }} />}
        label={<>The patient agrees to get messages about their visits on WhatsApp
          <Typography component="span" variant="body2" color="textSecondary" sx={{ display: 'block' }}>
            Without this, the clinic phones them instead.</Typography></>} />
    </Stack>
  );
}
