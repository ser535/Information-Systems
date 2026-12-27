import {
  Component,
  ElementRef,
  viewChild,
  output,
  input,
  inject,
  Pipe,
  PipeTransform,
} from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Store } from '../core/store';
import { Role, roles, matches } from '../core/model';
const fmt = new Intl.NumberFormat('ru-RU', {
  style: 'currency',
  currency: 'RUB',
  minimumFractionDigits: 0,
  maximumFractionDigits: 2,
});
@Pipe({ name: 'rub' })
export class Rub implements PipeTransform {
  transform(n: number) {
    return fmt.format(n);
  }
}
@Component({ selector: 'lf-modal', templateUrl: './modal.html' })
export class Modal {
  s = inject(Store);
  private static count = 0;
  titleId = 'dialog-title-' + ++Modal.count;
  heading = input.required<string>();
  dismiss = output<void>();
  box = viewChild.required<ElementRef<HTMLDialogElement>>('box');
  ngAfterViewInit() {
    const dialog = this.box().nativeElement;
    dialog.showModal();
    // Keep the opening size when validation or suggestions change the content.
    dialog.style.height = dialog.offsetHeight + 'px';
  }
  cancel(e: Event) {
    e.preventDefault();
    if (!this.s.busy()) this.dismiss.emit();
  }
}
@Component({ selector: 'lf-picker', imports: [FormsModule], templateUrl: './picker.html' })
export class Picker {
  s = inject(Store);
  roles = roles;
  role = input.required<Role>();
  selected = input(0);
  picked = output<number>();
  term = '';
  visible = false;
  ngOnChanges() {
    if (this.selected()) this.term = this.s.name(this.selected());
    else if (!this.visible) this.term = "";
  }
  add() {
    const query = this.selected() && this.term === this.s.name(this.selected()) ? '' : this.term.trim();
    this.visible = false;
    this.s.clear();
    this.s.adding.set({ role: this.role(), query, select: (id) => this.choose(id) });
  }
  ngOnDestroy() {
    if (this.s.adding()?.role === this.role()) this.s.adding.set(null);
  }
  get options() {
    const options = [];
    for (const person of this.s.data().people) {
      if (person.roles.includes(this.role()) && matches(person, this.term)) options.push(person);
      if (options.length === 20) break;
    }
    return options;
  }
  type(t: string) {
    this.term = t;
    this.visible = true;
    this.picked.emit(0);
  }
  chooseFirst() {
    if (this.options.length === 1) this.choose(this.options[0].id);
  }
  choose(id: number) {
    this.term = this.s.name(id);
    this.picked.emit(id);
    this.visible = false;
  }
}
