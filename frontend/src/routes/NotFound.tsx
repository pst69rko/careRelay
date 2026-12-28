import { Button } from '@mui/material';
import { Link } from 'react-router';
import { PageHeader } from '../components/ui';

export function NotFound() {
  return (
    <>
      <PageHeader title="Page not found" intro="This page does not exist, or you do not have access to it." />
      <Button component={Link} to="/" variant="contained">Go to the start</Button>
    </>
  );
}
