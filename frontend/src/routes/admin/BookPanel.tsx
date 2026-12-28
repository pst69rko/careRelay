import { useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Alert, Button, Stack, TextField, Typography } from '@mui/material';
import { ApiError } from '../../api/client';
import type { Booked, PatientSummary } from '../../api/types';
import { useAction } from '../../api/useAction';
import { PatientPicker, isComplete, useSavedPatient, type PatientChoice } from '../../components/PatientPicker';
import { say } from '../../components/toast';
import { SidePanel, errorText } from '../../components/ui';
import { whenIst } from '../../time/ist';

/** The hospital administrator books a chosen time: who is coming, and why. The patient hears about it on WhatsApp. */
export function BookPanel({ slotId, startAt, doctorName, patient, onClose, onBooked }: {
  slotId: string; startAt: string; doctorName: string; patient?: PatientSummary; onClose: () => void; onBooked?: () => void;
}) {
  const [who, setWho] = useState<PatientChoice | null>(!patient ? null : patient.whatsappNumber ? { kind: 'known', patient }
    : { kind: 'details', id: patient.id, fullName: patient.alias, whatsappNumber: '', consent: false });
  const [purpose, setPurpose] = useState('');
  const saved = useSavedPatient();
  const qc = useQueryClient();
  const send = useAction<Booked>({ invalidate: [['slots'], ['board'], ['record'], ['patients']] });
  const book = useMutation({
    mutationFn: async () => {
      const p = await saved(who!);
      setWho({ kind: 'known', patient: p });
      await send.mutateAsync({ path: '/admin/bookings', json: { slotId, patientId: p.id, purpose: purpose.trim() } });
      return p;
    },
    onSuccess: (p) => {
      say(p.messages === 'ON' ? `Booked. ${p.alias} gets a WhatsApp message.` : `Booked. Please tell ${p.alias}; no WhatsApp message is sent.`);
      onClose();
      onBooked?.();
    },
    onError: () => { qc.invalidateQueries({ queryKey: ['slots'] }); qc.invalidateQueries({ queryKey: ['board'] }); },
  });
  const taken = book.error instanceof ApiError && book.error.code === 'SLOT_TAKEN';

  return (
    <SidePanel title={whenIst(startAt)} onClose={onClose}>
      <Typography color="textSecondary" sx={{ mt: 1 }}>With {doctorName}</Typography>
      <Stack component="form" sx={{ gap: 3, mt: 4 }} onSubmit={(e) => { e.preventDefault(); book.mutate(); }}>
        <PatientPicker value={who} onChange={setWho} />
        <TextField label="Reason for the visit" required value={purpose} onChange={(e) => setPurpose(e.target.value)}
          placeholder="For example knee pain, follow-up" slotProps={{ htmlInput: { maxLength: 200 }, inputLabel: { shrink: true } }}
          helperText="Seen by the clinic only. It is never put in a message." />
        {book.isError && <Alert severity="error">{taken ? 'Someone has just taken that time. Please choose another.' : errorText(book.error)}</Alert>}
        <Button type="submit" variant="contained" disabled={book.isPending || !isComplete(who) || !purpose.trim() || taken}>Book this visit</Button>
      </Stack>
    </SidePanel>
  );
}
