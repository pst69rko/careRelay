import { Button, Typography } from '@mui/material';
import { Link } from 'react-router';

export function NotFound() {
  return (
    <>
      <Typography variant="h1">Page not found</Typography>
      <Typography color="text.secondary" sx={{ mt: 1 }}>This page does not exist, or you do not have access to it.</Typography>
      <Button component={Link} to="/" variant="contained" sx={{ mt: 3 }}>Go to start</Button>
    </>
  );
}
