import { defineConfig } from 'vitest/config';
import react from '@vitejs/plugin-react';

// In dev, Quarkus (Quinoa) starts this Vite server and proxies it on http://localhost:8284,
// so the app is opened through Quarkus and /api calls reach the Java backend.
export default defineConfig({
  plugins: [react()],
  // The tests (`npm test`, also run by `mvn verify`): Vitest reads this section, the counterpart of the
  // surefire configuration of a Maven module.
  test: {
    // a fake browser (window, document, localStorage) in plain Node: components can be rendered without a real one
    environment: 'jsdom',
    // runs before each test file: adds the jest-dom matchers (toBeInTheDocument...) and the Mantine stubs
    setupFiles: ['src/test/setup.ts'],
    include: ['src/**/*.test.{ts,tsx}'],
    coverage: {
      provider: 'v8',
      // lcov is read by SonarQube Cloud (sonar.javascript.lcov.reportPaths in the pom), text is for the console
      // projectRoot: the paths of the lcov file start at the Maven module (src/main/webui/src/...), as Sonar expects
      reporter: ['text', ['lcov', { projectRoot: '../../..' }]],
      reportsDirectory: 'coverage',
      // all the source files, also those no test imports yet: they show as 0% instead of being missing
      include: ['src/**/*.{ts,tsx}'],
      exclude: ['src/**/*.test.{ts,tsx}', 'src/test/**', 'src/**/*.d.ts'],
    },
  },
});
