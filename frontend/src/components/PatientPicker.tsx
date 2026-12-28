import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Autocomplete, TextField } from '@mui/material';
import { api } from '../api/client';
import type { PatientSummary } from '../api/types';

/** Reception picks a patient by alias (staff-assisted booking records both identities, T01). */
export function PatientPicker({ value, onChange, bare }: {
  value: PatientSummary | null; onChange: (p: PatientSummary | null) => void; bare?: boolean;
}) {
  const [q, setQ] = useState('');
  const found = useQuery({
    queryKey: ['patients', q],
    queryFn: () => api<PatientSummary[]>('/admin/patients' + (q ? `?q=${encodeURIComponent(q)}` : '')),
  });
  return (
    <Autocomplete fullWidth options={found.data ?? []} value={value}
      getOptionLabel={(p) => p.alias} isOptionEqualToValue={(a, b) => a.id === b.id}
      onChange={(_, p) => onChange(p)} onInputChange={(_, text) => setQ(text)} loading={found.isLoading}
      renderInput={(params) => (
        <TextField {...params} label="Patient" placeholder="Choose by alias"
          slotProps={{ ...params.slotProps, inputLabel: { ...params.slotProps.inputLabel, shrink: true },
            input: { ...params.slotProps.input, ...(bare ? { disableUnderline: true } : {}) } }} />
      )} />
  );
}
