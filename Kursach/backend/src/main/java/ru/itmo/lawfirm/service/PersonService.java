package ru.itmo.lawfirm.service;

import java.util.*;
import java.math.BigDecimal;

import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import ru.itmo.lawfirm.api.ApiException;
import ru.itmo.lawfirm.api.Requests.*;
import ru.itmo.lawfirm.model.*;
import ru.itmo.lawfirm.repository.*;

@Service
public class PersonService {
    private final PersonRepository persons;
    private final IndividualRepository individuals;
    private final LegalEntityRepository organizations;
    private final ClientRepository clients;
    private final AgentRepository agents;
    private final OpponentRepository opponents;
    private final SqlFunctionRepository sql;
    private final EntityManager em;

    public PersonService(PersonRepository persons, IndividualRepository individuals, LegalEntityRepository organizations,
                         ClientRepository clients, AgentRepository agents, OpponentRepository opponents, SqlFunctionRepository sql, EntityManager em) {
        this.persons = persons;
        this.individuals = individuals;
        this.organizations = organizations;
        this.clients = clients;
        this.agents = agents;
        this.opponents = opponents;
        this.sql = sql;
        this.em = em;
    }

    public record PersonView(Person person, Individual individual, LegalEntity legalEntity, Client client, Agent agent,
                             Opponent opponent) {
    }

    private static String clean(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private void validate(PersonInput in) {
        boolean individual = clean(in.fullName()) != null, legal = clean(in.name()) != null;
        if (individual == legal)
            throw ApiException.bad("Specify exactly one of fullName (individual) or name (legal entity)");
        if (individual && (clean(in.inn()) != null || clean(in.ogrn()) != null || clean(in.shortName()) != null))
            throw ApiException.bad("Company fields are not applicable to an individual");
        if (legal && in.birthDate() != null) throw ApiException.bad("birthDate is not applicable to a legal entity");
    }

    @Transactional(readOnly = true)
    public List<SqlFunctionRepository.Duplicate> findDuplicates(PersonInput in) {
        validate(in);
        return sql.findPersonDuplicates(clean(in.phone()), clean(in.email()), clean(in.fullName()), in.birthDate(), clean(in.inn()), clean(in.ogrn()), clean(in.name()));
    }

    @Transactional
    public PersonView create(PersonInput in) {
        validate(in);
        sql.lockPersonRegistration();
        var matches = findDuplicates(in);
        if (!matches.isEmpty() && !in.confirmNew())
            throw new ApiException(HttpStatus.CONFLICT, "Possible duplicates; select an existing person or explicitly confirm creation", matches);
        Person p = new Person();
        p.phone = clean(in.phone());
        p.email = clean(in.email());
        p.address = clean(in.address());
        persons.saveAndFlush(p);
        if (clean(in.fullName()) != null) {
            Individual i = new Individual();
            i.personId = p.id;
            i.fullName = clean(in.fullName());
            i.birthDate = in.birthDate();
            em.persist(i);
        } else {
            LegalEntity l = new LegalEntity();
            l.personId = p.id;
            l.name = clean(in.name());
            l.shortName = clean(in.shortName());
            l.inn = clean(in.inn());
            l.ogrn = clean(in.ogrn());
            em.persist(l);
        }
        em.flush();
        em.refresh(p);
        return get(p.id);
    }

    @Transactional
    public PersonView update(int id, PersonInput in) {
        validate(in);
        sql.lockPersonRegistration();
        Person p = require(id);
        var matches = findDuplicates(in).stream().filter(x -> x.candidateId() != id).toList();
        if (!matches.isEmpty() && !in.confirmNew())
            throw new ApiException(HttpStatus.CONFLICT, "Possible duplicates", matches);
        var individual = individuals.findById(id);
        var organization = organizations.findById(id);
        if (individual.isPresent() != (clean(in.fullName()) != null) || organization.isPresent() != (clean(in.name()) != null))
            throw ApiException.bad("Changing the person subtype is not supported");
        p.phone = clean(in.phone());
        p.email = clean(in.email());
        p.address = clean(in.address());
        individual.ifPresent(i -> {
            i.fullName = clean(in.fullName());
            i.birthDate = in.birthDate();
        });
        organization.ifPresent(l -> {
            l.name = clean(in.name());
            l.shortName = clean(in.shortName());
            l.inn = clean(in.inn());
            l.ogrn = clean(in.ogrn());
        });
        em.flush();
        return get(id);
    }

    @Transactional
    public PersonView removeClientRole(int id) {
        sql.lockPersonRegistration();
        require(id);
        if (!clients.existsById(id)) throw ApiException.missing("Client role not found");
        clients.deleteById(id);
        em.flush();
        em.clear();
        return get(id);
    }

    @Transactional
    public PersonView assignRole(int id, RoleInput in, int actor) {
        sql.lockPersonRegistration();
        require(id);
        switch (in.role().toUpperCase(Locale.ROOT)) {
            case "CLIENT" -> {
                if (!clients.existsById(id)) {
                    Client x = new Client();
                    x.personId = id;
                    x.createdBy = actor;
                    em.persist(x);
                }
            }
            case "OPPONENT" -> {
                if (!opponents.existsById(id)) {
                    Opponent x = new Opponent();
                    x.personId = id;
                    x.createdBy = actor;
                    em.persist(x);
                }
            }
            case "AGENT" -> {
                Agent x = agents.findById(id).orElse(null);
                if (x == null) {
                    x = new Agent();
                    x.personId = id;
                    x.createdBy = actor;
                    x.commissionDefault = in.commissionDefault();
                    em.persist(x);
                } else x.commissionDefault = in.commissionDefault();
            }
            default -> throw ApiException.bad("Role must be CLIENT, AGENT or OPPONENT");
        }
        em.flush();
        em.clear();
        return get(id);
    }

    @Transactional(readOnly = true)
    public PersonView get(int id) {
        return new PersonView(require(id), individuals.findById(id).orElse(null), organizations.findById(id).orElse(null),
                clients.findById(id).orElse(null), agents.findById(id).orElse(null), opponents.findById(id).orElse(null));
    }

    @Transactional(readOnly = true)
    public List<PersonView> list() {
        return persons.findAll().stream().map(p -> get(p.id)).toList();
    }

    private Person require(int id) {
        return persons.findById(id).orElseThrow(() -> ApiException.missing("Person not found"));
    }
}
