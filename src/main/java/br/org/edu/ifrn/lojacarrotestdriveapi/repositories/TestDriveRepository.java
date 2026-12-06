package br.org.edu.ifrn.lojacarrotestdriveapi.repositories;

import br.org.edu.ifrn.lojacarrotestdriveapi.models.TestDrive;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface TestDriveRepository extends JpaRepository<TestDrive, Long> {
    List<TestDrive> findByIdUsuario(Long idUsuario);
    List<TestDrive> findByIdCarro(Long idCarro);
}