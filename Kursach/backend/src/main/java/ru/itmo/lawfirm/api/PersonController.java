package ru.itmo.lawfirm.api;

import java.security.Principal;
import java.util.List;

import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;
import ru.itmo.lawfirm.api.Requests.*;
import ru.itmo.lawfirm.repository.SqlFunctionRepository;
import ru.itmo.lawfirm.service.*;

@RestController
@RequestMapping("/api/persons")
@org.springframework.context.annotation.Profile("legacy")
public class PersonController {
    private final PersonService persons;
    private final AccountService accounts;

    public PersonController(PersonService persons, AccountService accounts) {
        this.persons = persons;
        this.accounts = accounts;
    }

    @GetMapping
    public List<PersonService.PersonView> list() {
        return persons.list();
    }

    @GetMapping("/{id}")
    public PersonService.PersonView get(@PathVariable int id) {
        return persons.get(id);
    }

    @PostMapping("/duplicates")
    public List<SqlFunctionRepository.Duplicate> duplicates(@Valid @RequestBody PersonInput in) {
        return persons.findDuplicates(in);
    }

    @PostMapping
    public PersonService.PersonView create(@Valid @RequestBody PersonInput in) {
        return persons.create(in);
    }

    @PutMapping("/{id}")
    public PersonService.PersonView update(@PathVariable int id, @Valid @RequestBody PersonInput in) {
        return persons.update(id, in);
    }

    @DeleteMapping("/{id}/roles/client")
    public PersonService.PersonView removeClient(@PathVariable int id) {
        return persons.removeClientRole(id);
    }

    @PostMapping("/{id}/roles")
    public PersonService.PersonView assign(@PathVariable int id, @Valid @RequestBody RoleInput in, Principal p) {
        return persons.assignRole(id, in, accounts.actor(p.getName()));
    }
}
