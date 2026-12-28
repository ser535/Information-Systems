import { bootstrapApplication } from '@angular/platform-browser';
import { provideHttpClient } from '@angular/common/http';
import { Admin } from './admin';

bootstrapApplication(Admin, { providers: [provideHttpClient()] });
