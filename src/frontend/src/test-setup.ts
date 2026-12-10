import { cleanup } from '@testing-library/react'
import { afterEach } from 'vitest'

// React Testing Library clears the page between tests only when afterEach is a global,
// which it is not in this setup, so each test's leftovers are removed here.
afterEach(cleanup)
